package com.example.common.ws;

import com.example.common.AuthPrincipal;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

/**
 * 房间登记组件：聊天室在线状态的唯一事实来源。
 *
 * "谁在房间里"本来就是内存里的事实。原来把它另外写进数据库（chat_room.currentUser），
 * 于是多出一份会不一致的副本：被拒绝的连接在断开回调里照样扣减、服务重启后内存清空而库里的数字还在、
 * 两张平行的会话表与一个计数对不上。现在人数就是登记的会话数，不读写数据库。
 *
 * 规则：
 * - 容量校验与登记在一个原子操作里完成（对同一个房间的并发加入串行执行），名额不会被超额占用；
 * - 只有登记成功的会话在离开时才改变人数；
 * - 同一身份（类型 + 编号）在一个房间里只能有一条会话；
 * - 每个会话的发送走自己的待发队列，单飞排水：同一会话的发送串行、顺序不乱，
 *   一个卡住的会话只占住一个发送线程，不拖累别人。
 *
 * 纯 Java，不引用任何 javax.websocket 类型，所以可以脱离容器做单元测试。
 */
@Component
public class RoomRegistry {

    private static final Logger log = LoggerFactory.getLogger(RoomRegistry.class);

    /** 每个连接的发送速率上限：平均每秒 2 条，允许 2 条的突发 */
    static final double MESSAGES_PER_SECOND = 2.0;
    static final double BURST = 2.0;

    /** 会话的身份与展示信息（不可变） */
    public record SessionInfo(AuthPrincipal principal, String displayName, String avatar) {
    }

    /** 加入结果：成功，或带原因的拒绝 */
    public record JoinResult(boolean accepted, String reason) {

        private static final JoinResult OK = new JoinResult(true, null);

        public static JoinResult ok() {
            return OK;
        }

        public static JoinResult rejected(String reason) {
            return new JoinResult(false, reason);
        }
    }

    /** 一条已登记的会话 */
    public static final class Member {
        private final SessionInfo info;
        private final SessionChannel channel;
        private final Executor senders;
        private final TokenBucket limiter = new TokenBucket(MESSAGES_PER_SECOND, BURST);
        private final ConcurrentLinkedQueue<String> pending = new ConcurrentLinkedQueue<>();
        private final AtomicBoolean draining = new AtomicBoolean(false);

        private Member(SessionInfo info, SessionChannel channel, Executor senders) {
            this.info = info;
            this.channel = channel;
            this.senders = senders;
        }

        public SessionInfo info() {
            return info;
        }

        public SessionChannel channel() {
            return channel;
        }

        /** 取一个发送令牌；没有就说明这个连接发得太快 */
        public boolean tryAcquire() {
            return limiter.tryAcquire();
        }

        private void offer(String text) {
            pending.offer(text);
            // 单飞：同一时刻只有一个人在排水这个会话的队列，后来的消息排队而不另起任务
            if (draining.compareAndSet(false, true)) {
                senders.execute(this::drain);
            }
        }

        private void drain() {
            try {
                String text;
                while ((text = pending.poll()) != null) {
                    try {
                        channel.send(text);
                    } catch (RuntimeException e) {
                        // 这个连接已经坏了：关闭它，丢掉它还没发出去的消息，不影响其它连接
                        log.warn("向会话 {} 发送失败，连接已关闭: {}", channel.id(), e.getMessage());
                        pending.clear();
                        channel.close("发送失败");
                        break;
                    }
                }
            } finally {
                draining.set(false);
                // 排水结束到这一刻之间又有人入了队：补一次
                if (!pending.isEmpty() && draining.compareAndSet(false, true)) {
                    senders.execute(this::drain);
                }
            }
        }
    }

    /**
     * 令牌桶：容量 BURST 个令牌，每秒补 MESSAGES_PER_SECOND 个；桶初始是满的，所以允许上来先发两条。
     * （Guava 的 RateLimiter 刚创建时没有存量令牌，连发两条第二条就会被拒，不符合"允许 2 条突发"的要求。）
     */
    private static final class TokenBucket {
        private final double permitsPerSecond;
        private final double capacity;
        private double stored;
        private long lastRefillNanos;

        TokenBucket(double permitsPerSecond, double capacity) {
            this.permitsPerSecond = permitsPerSecond;
            this.capacity = capacity;
            this.stored = capacity;
            this.lastRefillNanos = System.nanoTime();
        }

        synchronized boolean tryAcquire() {
            long now = System.nanoTime();
            stored = Math.min(capacity, stored + (now - lastRefillNanos) / 1_000_000_000.0 * permitsPerSecond);
            lastRefillNanos = now;
            if (stored >= 1) {
                stored -= 1;
                return true;
            }
            return false;
        }
    }

    private final Map<Integer, Map<String, Member>> rooms = new ConcurrentHashMap<>();
    private final Executor senders;

    public RoomRegistry() {
        this(Executors.newFixedThreadPool(8, namedDaemonThreads()));
    }

    /** 测试用：可以传入同步执行器（Runnable::run）或自定义线程池 */
    public RoomRegistry(Executor senders) {
        this.senders = senders;
    }

    private static ThreadFactory namedDaemonThreads() {
        AtomicInteger counter = new AtomicInteger();
        return runnable -> {
            Thread thread = new Thread(runnable, "ws-sender-" + counter.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        };
    }

    /**
     * 登记一条会话。容量校验、重复加入校验与登记在同一个原子操作里完成。
     *
     * @param capacity 房间容量（maxUser）
     */
    public JoinResult join(int roomId, SessionChannel channel, SessionInfo info, int capacity) {
        JoinResult[] result = new JoinResult[1];
        rooms.compute(roomId, (key, existing) -> {
            Map<String, Member> members = existing == null ? new ConcurrentHashMap<>() : existing;
            if (members.size() >= capacity) {
                result[0] = JoinResult.rejected("房间已满");
                return members;
            }
            for (Member member : members.values()) {
                if (member.info().principal().equals(info.principal())) {
                    result[0] = JoinResult.rejected("你已经在此聊天室中");
                    return members;
                }
            }
            members.put(channel.id(), new Member(info, channel, senders));
            result[0] = JoinResult.ok();
            return members;
        });
        return result[0];
    }

    /**
     * 注销一条会话。只有登记过的会话才会改变人数——被拒绝的连接走到断开回调时什么也不做。
     *
     * @return 是否确实注销了一条
     */
    public boolean leave(int roomId, String sessionId) {
        Map<String, Member> members = rooms.get(roomId);
        if (members == null) {
            return false;
        }
        Member removed = members.remove(sessionId);
        if (members.isEmpty()) {
            rooms.remove(roomId, members);
        }
        return removed != null;
    }

    public Optional<Member> member(int roomId, String sessionId) {
        Map<String, Member> members = rooms.get(roomId);
        return members == null ? Optional.empty() : Optional.ofNullable(members.get(sessionId));
    }

    /** 房间内已登记的会话（身份与展示信息），顺序不保证 */
    public List<SessionInfo> members(int roomId) {
        Map<String, Member> members = rooms.get(roomId);
        return members == null ? List.of()
                : members.values().stream().map(Member::info).collect(Collectors.toList());
    }

    /** 房间内的全部会话（含发送通道），踢人任务用 */
    public List<Member> sessions(int roomId) {
        Map<String, Member> members = rooms.get(roomId);
        return members == null ? List.of() : new ArrayList<>(members.values());
    }

    public List<Integer> roomIds() {
        return new ArrayList<>(rooms.keySet());
    }

    /** 房间在线人数 = 已登记的会话数 */
    public int size(int roomId) {
        Map<String, Member> members = rooms.get(roomId);
        return members == null ? 0 : members.size();
    }

    /** 全部房间的在线人数之和 */
    public int totalOnline() {
        return rooms.values().stream().mapToInt(Map::size).sum();
    }

    /** 向房间内每个会话发送一条消息。任何一个会话发送失败都不影响其余会话。 */
    public void broadcast(int roomId, String text) {
        for (Member member : sessions(roomId)) {
            member.offer(text);
        }
    }

    /** 向房间内的某一条会话发送（错误提示只回给发送者） */
    public void sendTo(int roomId, String sessionId, String text) {
        member(roomId, sessionId).ifPresent(member -> member.offer(text));
    }

    /** 向某个身份在任意房间的会话发送（预约结算通知等；不在线则忽略） */
    public void sendToIdentity(AuthPrincipal.Type type, Integer id, String text) {
        for (Integer roomId : roomIds()) {
            for (Member member : sessions(roomId)) {
                AuthPrincipal principal = member.info().principal();
                if (principal.getType() == type && principal.getId().equals(id)) {
                    member.offer(text);
                }
            }
        }
    }

    /** 向所有在线的某类身份发送（举报提醒发给管理员） */
    public void sendToType(AuthPrincipal.Type type, String text) {
        for (Integer roomId : roomIds()) {
            for (Member member : sessions(roomId)) {
                if (member.info().principal().getType() == type) {
                    member.offer(text);
                }
            }
        }
    }
}
