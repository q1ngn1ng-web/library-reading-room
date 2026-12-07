# Proposal: ws-room-consistency（聊天室在线人数一致性）【已被收编，勿单独实施】

> ⚠️ **2026-12-06 起本变更由 `ws-session-integrity` 收编。**
> 新变更是本文的超集：保留下面的根因分析与验收 1–5，并追加"重启后人数只增不减""并发写同一会话丢消息""消息校验与限频""楼层匹配""管理员代约"等项。请直接实施新变更的 `proposal.md` / `design.md` / `tasks.md`；新变更归档时把本目录一并删除。

> 状态：带教走查（2026-10-27）发现的根因缺陷，proposal 已写、未实现。实现前需用户确认细节。

## 为什么

`chat_room.currentUser` 在三个场景下会**无进减**漂移为负：

1. **拒绝连接误扣减（根因）**：`WebSocketServer.onOpen` 在校验失败时（无 token/房间不存在/房间满/无有效预约/重复加入）直接 `session.close()`——容器随后仍会回调 `@OnClose`，而 `onClose` 只要 `roomSessions` 中存在该房间就会无条件执行 `updateCurrentUser(roomId, -1)`。被拒连接从未 `+1`，却稳定 `-1`。
2. **重复加入双扣减**：用户已在房间中再次发起连接，旧会话仍在——拒绝新连接时同样触发一次多余扣减。
3. 项目已为此打补丁：`ChatRoomService` 启动时 `fixNegativeUserCounts()` 修复负数、`updateCurrentUser` SQL 里 `CASE` 兜底为 0——**症状被自愈，根因未修**，且补丁掩盖了真实在线人数的失真（可能长期偏低）。

附带问题：`onClose` 中 `roomSessions.get(roomId).remove(...)` 与 `roomUsers.get(roomId)` 未判空（房间被删除/并发时序下可能 NPE）。

## 改什么

- **闭环原则**：只有成功注册进 `roomSessions/roomUsers` 的会话，断开时才参与人数扣减与 userList 广播。实现上把"注册成功"作为 onClose 扣减的前置条件（如 onClose 先检查该 session 是否在 roomUsers 中，存在才扣减）。
- 拒绝路径统一收口为一个 `reject(session, roomId, reason)` 私有方法，明确"拒绝不触碰人数与用户列表"。
- 修正 `onClose` 的空指针防御（房间映射不存在时直接返回）。
- `fixNegativeUserCounts()` 启动自愈保留一期，作为历史脏数据的清理；根因修复上线后验证一段时间无负数，再评估移除（非目标里不含它，避免一次性绑死）。

## 非目标

- 不做多实例下的在线人数集中化（Redis 集中存储属集群化演进，单实例不改）
- 不改房间满员的准入判定逻辑（`getCurrentUser() >= getMaxUser()` 本身不变）
- 不做人数对账的定时任务（根因修复后应守恒，无需补偿）

## 验收

1. 房间满员后新连接被拒：被拒 N 次后 `currentUser` 不变，房间内用户列表广播不变
2. 无 token/坏 token/无有效预约三种拒绝：人数与用户列表均不变
3. 同一用户重复加入被拒：人数不变；其旧会话断开后人数正确 -1
4. 正常进出守恒：N 个用户加入再全部离开后 `currentUser` 回到初始值（单测 + 服务器手测各一次）
5. 删除房间时有用户在线：不抛 NPE，相关会话被正常关闭
