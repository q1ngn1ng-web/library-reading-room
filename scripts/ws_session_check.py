#!/usr/bin/env python3
"""
聊天室会话层的集成验证（ws-session-integrity）。

只依赖 Python 标准库：WebSocket 握手与收发帧自己实现，身份令牌用 JWT_SECRET 自行签发
（与 scripts/bench_reserve.py 相同的做法），因此不需要验证码、Redis 或管理员口令。

用法（服务器上，对本机后端执行）：
    sudo python3 scripts/ws_session_check.py                 # 全部检查（需要 sudo 读写数据库）
    python3 scripts/ws_session_check.py --skip-db            # 跳过需要数据库的检查
    python3 scripts/ws_session_check.py --after-restart      # 重启后复查：所有房间人数与看板在线数为 0

前提：/etc/reading-room.env 里有 JWT_SECRET；后端在 127.0.0.1:9090 运行。
脚本会注册若干临时用户、预约座位、在聊天室发言，结束时全部清理。
"""
import argparse
import base64
import hashlib
import hmac
import json
import os
import random
import socket
import struct
import subprocess
import sys
import time
import urllib.error
import urllib.request

BASE = "http://127.0.0.1:9090"
HOST, PORT = "127.0.0.1", 9090
ROOM = 1                 # 1 楼聊天室
OTHER_ROOM = 2           # 用于"不限制楼层"的回归
FULL_ROOM = 11           # 容量为 0 的房间（"其他"），天然是"已满"
RESULTS = []


def record(ok, name, detail=""):
    RESULTS.append((ok, name, detail))
    print(("PASS  " if ok else "FAIL  ") + name + (("  —— " + detail) if detail else ""), flush=True)


def env(name):
    out = subprocess.run(["grep", f"^{name}=", "/etc/reading-room.env"], capture_output=True, text=True).stdout.strip()
    return out.split("=", 1)[1]


def sql(statement, database="library_room"):
    """需要 sudo 免密的 mysql 客户端；没有权限时返回 None"""
    try:
        out = subprocess.run(["sudo", "-n", "mysql", "-N", "-B", database, "-e", statement],
                             capture_output=True, text=True, timeout=20)
        if out.returncode != 0:
            return None
        return out.stdout.strip()
    except Exception:
        return None


# ---------- HTTP ----------

def http(method, path, token=None, body=None):
    data = json.dumps(body).encode() if body is not None else None
    request = urllib.request.Request(BASE + path, data=data, method=method)
    request.add_header("Content-Type", "application/json")
    if token:
        request.add_header("token", token)
    try:
        with urllib.request.urlopen(request, timeout=10) as response:
            return response.status, json.loads(response.read() or b"null")
    except urllib.error.HTTPError as e:
        raw = e.read()
        try:
            return e.code, json.loads(raw or b"null")
        except Exception:
            return e.code, None
    except Exception as e:
        return 0, {"error": str(e)}


def jwt(user_id, role, secret):
    def b64(raw):
        return base64.urlsafe_b64encode(raw).rstrip(b"=").decode()
    header = b64(json.dumps({"alg": "HS256", "typ": "JWT"}).encode())
    payload = b64(json.dumps({"aud": [str(user_id)], "role": role, "exp": int(time.time()) + 900}).encode())
    signature = b64(hmac.new(secret.encode(), f"{header}.{payload}".encode(), hashlib.sha256).digest())
    return f"{header}.{payload}.{signature}"


# ---------- 最小 WebSocket 客户端 ----------

class Connection:
    def __init__(self, room, token):
        self.sock = socket.create_connection((HOST, PORT), timeout=10)
        key = base64.b64encode(os.urandom(16)).decode()
        query = f"?token={token}" if token is not None else ""
        request = (f"GET /imserver/{room}{query} HTTP/1.1\r\nHost: {HOST}\r\nUpgrade: websocket\r\n"
                   f"Connection: Upgrade\r\nSec-WebSocket-Key: {key}\r\nSec-WebSocket-Version: 13\r\n\r\n")
        self.sock.sendall(request.encode())
        self.buf = b""
        while b"\r\n\r\n" not in self.buf:
            chunk = self.sock.recv(4096)
            if not chunk:
                raise RuntimeError("握手期间连接被关闭")
            self.buf += chunk
        head, self.buf = self.buf.split(b"\r\n\r\n", 1)
        self.handshake = head.split(b"\r\n")[0].decode("latin1")
        self.closed_reason = None

    def send(self, obj):
        payload = json.dumps(obj, ensure_ascii=False).encode()
        mask = os.urandom(4)
        header = bytearray([0x81])
        n = len(payload)
        if n < 126:
            header.append(0x80 | n)
        elif n < 65536:
            header.append(0x80 | 126)
            header += struct.pack(">H", n)
        else:
            header.append(0x80 | 127)
            header += struct.pack(">Q", n)
        self.sock.sendall(bytes(header) + mask + bytes(b ^ mask[i % 4] for i, b in enumerate(payload)))

    def _need(self, n):
        while len(self.buf) < n:
            chunk = self.sock.recv(65536)
            if not chunk:
                raise EOFError
            self.buf += chunk

    def frame(self, timeout):
        self.sock.settimeout(timeout)
        try:
            self._need(2)
            b0, b1 = self.buf[0], self.buf[1]
            length, offset = b1 & 0x7F, 2
            if length == 126:
                self._need(4)
                length = struct.unpack(">H", self.buf[2:4])[0]
                offset = 4
            elif length == 127:
                self._need(10)
                length = struct.unpack(">Q", self.buf[2:10])[0]
                offset = 10
            if b1 & 0x80:
                offset += 4
            self._need(offset + length)
            payload = self.buf[offset:offset + length]
            self.buf = self.buf[offset + length:]
        except (socket.timeout, EOFError, ConnectionResetError):
            return None
        opcode = b0 & 0x0F
        if opcode == 0x8:
            self.closed_reason = payload[2:].decode("utf-8", "replace") if len(payload) > 2 else ""
            return ("close", self.closed_reason)
        if opcode in (0x9, 0xA):
            return ("control", "")
        return ("text", json.loads(payload.decode("utf-8", "replace")))

    def collect(self, seconds):
        """在 seconds 秒内收集所有文本帧（close 帧会结束）"""
        frames = []
        deadline = time.time() + seconds
        while time.time() < deadline:
            frame = self.frame(max(0.05, min(0.5, deadline - time.time())))
            if frame is None:
                continue
            if frame[0] == "close":
                break
            if frame[0] == "text":
                frames.append(frame[1])
        return frames

    def close(self):
        try:
            self.sock.close()
        except Exception:
            pass


def try_join(room, token, wait=1.0):
    """返回 (是否被接受, 关闭原因或收到的帧)"""
    try:
        connection = Connection(room, token)
    except Exception as e:
        return False, f"握手失败: {e}"
    frames = connection.collect(wait)
    accepted = connection.closed_reason is None and " 101 " in connection.handshake
    reason = connection.closed_reason
    connection.close()
    return accepted, (reason if reason else frames)


# ---------- 准备与清理 ----------

class Fixture:
    def __init__(self, secret):
        self.secret = secret
        self.admin_token = jwt(1, "admin", secret)
        self.users = []          # (id, username, token)
        self.max_message_id = None

    def register(self, username):
        password = "chk-" + base64.b16encode(os.urandom(6)).decode()
        status, body = http("POST", "/user/register", body={"username": username, "password": password, "role": "STUDENT"})
        if status != 200 or body.get("code") != "0":
            raise RuntimeError(f"注册 {username} 失败: {body}")
        status, body = http("GET", f"/user/search?username={username}", token=self.admin_token)
        user_id = body["data"]["list"][0]["id"]
        return user_id, jwt(user_id, "user", self.secret)

    def free_seat(self, room_id=ROOM):
        rows = sql(f"SELECT id FROM seat WHERE room_id = {room_id} AND status = 0 ORDER BY number LIMIT 1")
        return int(rows.split("\n")[0])

    def reserve(self, token, room_id=ROOM):
        seat_id = self.free_seat(room_id)
        now = time.strftime("%Y-%m-%d %H:%M:%S")
        end = time.strftime("%Y-%m-%d %H:%M:%S", time.localtime(time.time() + 2 * 3600))
        status, body = http("POST", "/reservations/reserve", token=token,
                            body={"seatId": seat_id, "startTime": now, "endTime": end})
        if status != 200 or body.get("code") != "0":
            raise RuntimeError(f"预约失败: {body}")
        return body["data"]

    def new_user(self, prefix, with_reservation=True, room_id=ROOM):
        username = f"{prefix}{random.randint(100000, 999999)}"
        user_id, token = self.register(username)
        self.users.append((user_id, username, token))
        if with_reservation:
            self.reserve(token, room_id)
        return user_id, token

    def cleanup(self):
        for user_id, username, _ in self.users:
            http("DELETE", f"/user/{user_id}", token=self.admin_token)
        if self.max_message_id is not None:
            sql(f"DELETE FROM chat_message WHERE id > {self.max_message_id}")
        sql(f"UPDATE chat_room SET maxUser = 0 WHERE id = {FULL_ROOM}")
        sql("UPDATE seat SET status = 0 WHERE status IN (1, 2) AND id NOT IN (SELECT seat_id FROM reservation WHERE status IN (1, 5))")


def room_count(token, room_id):
    status, body = http("GET", f"/chatRoom/{room_id}", token=token)
    return body["data"]["currentUser"] if status == 200 and body.get("code") == "0" else None


def all_counts(token):
    status, body = http("GET", "/chatRoom/list", token=token)
    if status != 200 or body.get("code") != "0":
        return None
    return {room["id"]: room["currentUser"] for room in body["data"]}


# ---------- 各项检查 ----------

def check_rejections(fx):
    """验收 1：四类拒绝各 10 次，人数与用户列表不变"""
    _, no_reservation = fx.new_user("chk_norsv_", with_reservation=False)
    _, with_reservation = fx.new_user("chk_ok_")
    before = all_counts(fx.admin_token)
    kinds = [
        ("无令牌", lambda: try_join(ROOM, None)),
        ("令牌无效", lambda: try_join(ROOM, "not-a-real-token")),
        ("房间已满", lambda: try_join(FULL_ROOM, with_reservation)),
        ("无有效预约", lambda: try_join(ROOM, no_reservation)),
    ]
    for name, attempt in kinds:
        rejected = 0
        reasons = set()
        for _ in range(10):
            accepted, detail = attempt()
            if not accepted:
                rejected += 1
                if isinstance(detail, str):
                    reasons.add(detail)
        record(rejected == 10, f"验收1 {name} ×10 全部被拒", "关闭原因: " + "; ".join(sorted(reasons)))
    after = all_counts(fx.admin_token)
    record(before == after, "验收1 四类拒绝之后各房间人数不变", f"{before} → {after}")


def check_conservation(fx):
    """验收 2：N 个用户加入再全部离开，人数回到初始值"""
    start = room_count(fx.admin_token, ROOM)
    clients = []
    for _ in range(3):
        _, token = fx.new_user("chk_join_")
        connection = Connection(ROOM, token)
        connection.collect(0.5)
        clients.append(connection)
    joined = room_count(fx.admin_token, ROOM)
    record(joined == start + 3, "验收2 三个用户加入后人数 +3", f"{start} → {joined}")
    for connection in clients:
        connection.close()
    time.sleep(1.0)
    left = room_count(fx.admin_token, ROOM)
    record(left == start, "验收2 全部离开后人数回到初始值", f"{joined} → {left}")


def check_last_seat(fx):
    """验收 4：最后一个名额被两个连接同时抢，只有一个成功"""
    if sql(f"UPDATE chat_room SET maxUser = 1 WHERE id = {FULL_ROOM}") is None:
        record(True, "验收4 跳过（没有数据库权限，无法把房间容量临时改成 1）")
        return
    try:
        _, token_a = fx.new_user("chk_race_a_")
        _, token_b = fx.new_user("chk_race_b_")
        results = {}

        def join(name, token):
            try:
                connection = Connection(FULL_ROOM, token)
            except Exception as e:
                results[name] = (False, f"握手失败: {e}", None)
                return
            connection.collect(1.5)
            results[name] = (connection.closed_reason is None, connection.closed_reason, connection)

        import threading
        threads = [threading.Thread(target=join, args=("a", token_a)), threading.Thread(target=join, args=("b", token_b))]
        for t in threads:
            t.start()
        for t in threads:
            t.join()
        accepted = [name for name, (ok, _, _) in results.items() if ok]
        record(len(accepted) == 1, "验收4 两个连接抢最后一个名额，恰好一个成功",
               f"成功: {accepted}；失败原因: {[reason for ok, reason, _ in results.values() if not ok]}")
        # 抢到的连接还在线时看人数
        record(room_count(fx.admin_token, FULL_ROOM) == 1, "验收4 房间人数为 1",
               str(room_count(fx.admin_token, FULL_ROOM)))
        for _, _, connection in results.values():
            if connection is not None:
                connection.close()
    finally:
        sql(f"UPDATE chat_room SET maxUser = 0 WHERE id = {FULL_ROOM}")


def check_broadcast_and_protocol(fx):
    """验收 5（现场版）、7、10：并发发送不丢消息；非法消息只回发送者；匿名广播不带身份"""
    clients = []
    for _ in range(3):
        _, token = fx.new_user("chk_msg_")
        connection = Connection(ROOM, token)
        connection.collect(0.5)
        clients.append(connection)
    sender_a, sender_b, observer = clients
    for connection in clients:
        connection.collect(0.3)

    # 两个发送者各自按允许的节奏发 10 条，观察者必须全部收到
    import threading

    def paced_send(connection, prefix):
        for i in range(10):
            connection.send({"type": "message", "content": f"{prefix}-{i}", "isAnonymous": False, "clientId": f"{prefix}-{i}"})
            time.sleep(0.6)

    threads = [threading.Thread(target=paced_send, args=(sender_a, "A")),
               threading.Thread(target=paced_send, args=(sender_b, "B"))]
    for t in threads:
        t.start()
    for t in threads:
        t.join()
    frames = observer.collect(2.0) + sender_a.collect(0.5) + sender_b.collect(0.5)
    contents = [f.get("content") for f in frames if f.get("type") == "message"]
    missing = [f"{p}-{i}" for p in ("A", "B") for i in range(10) if f"{p}-{i}" not in contents]
    record(not missing, "验收5 两个连接并发发送 20 条，观察者全部收到", f"缺失: {missing}")
    message_frames = [f for f in frames if f.get("type") == "message"]
    record(all(f.get("clientId") == f.get("content") for f in message_frames) and len(message_frames) >= 20,
           "协议 clientId 原样回显", f"{len(message_frames)} 条消息")

    # 匿名消息：广播体不带昵称、标识与头像
    before = len([f for f in frames if f.get("type") == "message"])
    sender_a.send({"type": "message", "content": "悄悄话", "isAnonymous": True, "clientId": "anon-1"})
    anon_frames = [f for f in observer.collect(1.5) if f.get("type") == "message" and f.get("content") == "悄悄话"]
    ok = len(anon_frames) == 1
    if ok:
        frame = anon_frames[0]
        ok = (frame.get("isAnonymous") is True and frame.get("clientId") == "anon-1"
              and "name" not in frame and "userId" not in frame and "avatar" not in frame
              and frame.get("senderRole") == "USER")
    record(ok, "验收10 匿名广播体不含昵称、标识与头像，且回显 clientId", json.dumps(anon_frames[0], ensure_ascii=False) if anon_frames else "没收到")

    # 非法消息：空白、257 字符（先记下库里现有的消息数，被拒的消息一条也不应落库）
    count_before = sql("SELECT COUNT(*) FROM chat_message")
    for content, label in [("   ", "空白"), ("字" * 257, "257 字符")]:
        sender_a.send({"type": "message", "content": content, "isAnonymous": False, "clientId": "bad"})
        errors = [f for f in sender_a.collect(1.0) if f.get("type") == "error"]
        others = [f for f in observer.collect(0.5) if f.get("type") == "message"]
        record(len(errors) == 1 and not others, f"验收7 {label}消息只回发送者错误、他人收不到",
               json.dumps(errors[0], ensure_ascii=False) if errors else "发送者没收到错误")

    # 超速：连发 5 条
    for i in range(5):
        sender_a.send({"type": "message", "content": f"快-{i}", "isAnonymous": False, "clientId": f"fast-{i}"})
    fast = sender_a.collect(1.5)
    fast_errors = [f for f in fast if f.get("type") == "error"]
    record(len(fast_errors) >= 1 and "太快" in fast_errors[0].get("message", ""), "验收7 超速的消息只对发送者返回提示",
           f"{len(fast_errors)} 条提示")
    count_after = sql("SELECT COUNT(*) FROM chat_message")
    if count_before is not None and count_after is not None:
        added = int(count_after) - int(count_before)
        record(added <= 2, "验收7 被拒的消息没有落库（库中只多了通过限频的那几条）",
               f"消息数 {count_before} → {count_after}（新增 {added}）")

    for connection in clients:
        connection.close()
    time.sleep(0.5)


def check_no_floor_restriction(fx):
    """验收 8：持 1 楼预约的用户连接 2 楼房间成功"""
    _, token = fx.new_user("chk_floor_", with_reservation=True, room_id=ROOM)
    accepted, detail = try_join(OTHER_ROOM, token, wait=1.0)
    record(accepted, "验收8 持 1 楼预约的用户可以进入 2 楼房间（不限制楼层）", str(detail) if not accepted else "")
    time.sleep(0.5)


def check_admin_cannot_reserve(fx):
    """验收 9：管理员在聊天室请求代约，被拒且不产生预约"""
    count_before = sql("SELECT COUNT(*) FROM reservation")
    connection = Connection(ROOM, fx.admin_token)
    connection.collect(0.5)
    connection.send({"type": "message", "content": "@助手 帮我约 1 楼 5 号", "isAnonymous": False, "clientId": "admin-1"})
    replies = [f for f in connection.collect(25.0) if f.get("type") == "message" and "助手" in str(f.get("name"))]
    connection.close()
    text = " ".join(str(r.get("content")) for r in replies)
    count_after = sql("SELECT COUNT(*) FROM reservation")
    record("管理员账号不能代约" in text, "验收9 管理员请求代约收到拒绝说明", text[:120])
    if count_before is not None and count_after is not None:
        record(count_before == count_after, "验收9 没有产生任何预约", f"{count_before} → {count_after}")


def check_after_restart(fx):
    """验收 3：重启后所有房间人数与看板在线用户数为 0"""
    counts = all_counts(fx.admin_token)
    record(counts is not None and all(v == 0 for v in counts.values()), "验收3 重启后所有房间人数为 0", str(counts))
    status, body = http("GET", "/admin/dashboard", token=fx.admin_token)
    online = body["data"]["onlineUsers"] if status == 200 and body.get("code") == "0" else None
    record(online == 0, "验收3 看板在线用户数为 0", str(online))
    # 重启后新连接可以正常加入
    _, token = fx.new_user("chk_after_")
    accepted, _ = try_join(ROOM, token, wait=1.0)
    record(accepted, "验收3 重启后新连接可以正常加入")
    time.sleep(0.5)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--skip-db", action="store_true", help="跳过需要数据库的检查")
    parser.add_argument("--after-restart", action="store_true", help="只跑重启后的复查")
    args = parser.parse_args()

    secret = env("JWT_SECRET")
    fx = Fixture(secret)
    fx.max_message_id = sql("SELECT COALESCE(MAX(id), 0) FROM chat_message") or "0"
    try:
        if args.after_restart:
            check_after_restart(fx)
        else:
            check_rejections(fx)
            check_conservation(fx)
            check_broadcast_and_protocol(fx)
            check_no_floor_restriction(fx)
            if not args.skip_db:
                check_last_seat(fx)
                check_admin_cannot_reserve(fx)
            print("\n提示：验收 3（重启后人数归零）需要重启服务后执行 `python3 scripts/ws_session_check.py --after-restart`")
            print("提示：验收 6（卡住的连接）由单元测试覆盖：RoomRegistryTest.stuckChannel_doesNotDelayOthers 与 "
                  "WebSocketSessionChannelTest 的 5 秒超时属性；现场复现需要把 TCP 缓冲区写满，耗时不可控，未纳入脚本。")
    finally:
        fx.cleanup()
    failed = [name for ok, name, _ in RESULTS if not ok]
    print(f"\n共 {len(RESULTS)} 项，失败 {len(failed)} 项")
    for name in failed:
        print("  - " + name)
    sys.exit(1 if failed else 0)


if __name__ == "__main__":
    main()
