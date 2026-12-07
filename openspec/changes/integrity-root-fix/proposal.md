# Proposal

> 级别 P1 · 估时约 3.5 个工作日 · 发现编号见 `openspec/docs/design-review-2026-12-06.md`
> **前置**：`security-hygiene` 先合入（两者都改 `UserService` 与 `ChatMessageService`）。

## Why

三类问题都出过事、都修过，但修的是症状，根因还在，所以它们换了个地方继续出现。

1. **映射静默 null**。10-26 的事故（定时释放座位从未生效、清理了 55 个悬空座位）之后，修法是给出事的 SQL 逐条补别名，并在注释里写成约定。根因配置至今没开，同样的 `select *` 写法在 `SeatDao`（4 条）和 `ChatMessageMapper`（2 条）里原样存在。它已经在别处显形：历史消息接口返回的 `isAnonymous` 是 null，页面刷新后匿名消息显示真实昵称。现有 41 个用例全是对 DAO 打桩的单测，结构上发现不了这一类问题。
2. **预约与座位的一致性只靠代码纪律**。座位侧的状态变更有前置条件，预约侧的三个 UPDATE 没有；结算的两条 UPDATE 在读路径和定时任务里不在同一事务。"悬空座位"清理过一次，产生它的机制还在。
3. **身份命名空间混用**。管理员 id 与用户 id 共用同一个上下文属性，聊天消息表的 `user_id` 外键却只指向用户表；管理员在聊天室让助手代约，会以同编号用户的身份下单。

另外，仓库现在建不出一个能跑的环境：建表脚本落后于代码，有一列全仓找不到 DDL，增量迁移散落在 openspec 目录里。

## What Changes

- **映射根因修复**：开启下划线转驼峰自动映射。既有显式别名保留不动。
- **映射回归**：引入针对真实 MySQL 的集成测试，每条自定义查询有一条"往返用例"，断言实体的全部非瞬态字段非空；CI 增加集成测试作业与覆盖率报告。
- **预约迁移带前置状态**：取消、签到、退座、各类结算的 UPDATE 都以迁移前状态为条件；条件不满足时整个操作失败且不产生写入。**BREAKING**：并发冲突时返回"状态已变化，请刷新"而不是静默覆盖。
- **结算原子化**：抽出独立的事务化结算器，读路径与定时任务都经它调用；通知移到事务提交之后发送。
- **时段由服务端约束**：开始时间不得早于当前时间（允许 2 分钟误差）、不得晚于 12 小时之后；单次预约 10 分钟到 12 小时；签到时限由服务端按开始时间加 30 分钟计算。**BREAKING**：过短、过期或远超 12 小时的时段被拒绝。（初稿是"开始时间取服务器接收时刻、不支持预约未来时段"，实施时因前端有开始时间选择器而改为约束范围，见 design 的 D7。）
- **删除用户联动**：删除前先结束其活跃预约并释放座位；其提交的举报按匿名处理。
- **检索修复**：管理端预约检索的楼层条件改为关联座位表。
- **身份命名空间**：请求上下文以"身份类型 + 标识"表示操作者；`chat_message` 增加 `sender_role`，管理员与助手消息不再关联用户账号；助手伪账号退役；非用户身份的代约请求一律拒绝。**BREAKING**：消息 JSON 新增 `senderRole`，管理员与助手消息的 `userId` 为空。
- **Flyway 基线**：以线上结构生成 V1，之后的结构变更全部版本化并在启动时自动执行；演示数据独立成脚本。**BREAKING**：直接导入 `library_room.sql` 的初始化方式废弃。

## 非目标

- "一人一活跃预约"的数据库约束——已由 `reservation-uniqueness` 立项，本变更不重复。
- 把惰性结算从读路径剥离——沿用 10-26 的设计取舍，列为 P2。
- 更换 ORM、引入 JPA；统一返回结构；拆分 `Params`；分层重构。
- WebSocket 会话层的重构——见 `ws-session-integrity`。本变更在 `WebSocketServer` 里只做最小改动：构造消息时带上发送者类型，调用助手时传入身份类型。
- 软删除——见待拍板 3。
- 定时对账任务——本变更只提供只读对账查询。

## Capabilities

### New Capabilities

- `data-mapping-integrity`：查询结果的自动映射、自定义查询的真实数据库回归、结构变更的版本化、从空环境可复现。
- `reservation-write-integrity`：预约状态迁移的前置条件、结算原子性、时段约束、删除用户联动、占用与预约的一致性对账。
- `identity-namespace`：操作者身份的表示、聊天消息的发送者类型、非用户身份的写操作限制。

### Modified Capabilities

无。既有 `reservation-lifecycle` 规格描述的终态与兜底行为保持不变，本变更只收紧其实现约束。

## Impact

**代码**

- `dao/`：`ReservationDao`（UPDATE 加条件）、`SeatDao`、`UserDao`、`ChatMessageDao`（删除或改写无界的全量查询）
- `service/`：`ReservationServiceImpl`、新增结算器、`UserService`、`AssistantService`、`ChatMessageService`
- `controller/`：全部控制器中的 `request.getAttribute("userId")` 替换为新上下文
- `common/`：`JwtInterceptor`（写入新上下文属性）、`WebSocketServer`（两处最小改动）
- `entity/`：`ChatMessage`、`ReservationStatus`
- `resources/application.yml`（映射开关、Flyway、调度线程池）；`pom.xml`（Flyway、JaCoCo）
- 新增 `src/main/resources/db/migration/`；新增 `src/test/java/.../it/`
- `.github/workflows/ci.yml`

**数据库**：`chat_message` 新增 `sender_role`、`user_id` 改可空、外键重建并回填；首次接入 Flyway 时对既有库自动打基线。

**接口**：消息 JSON 增加字段、`userId` 可空；预约接口对不合规时段返回业务错误。

**前端联动**：`frontend-hardening` 切片 C（消息身份适配）必须在本变更上线后发布；在此之前，管理员自己的消息会显示在左侧，属可接受的过渡表现。

**与其它在途变更的关系**

- `reservation-uniqueness`（0/6）：方案 A 的"写路径联动"任务与本变更都改 `reserve()` 与结算写路径。约定本变更先合入，该变更的 2.2 任务基于事务化结算器实现。
- `report-release`（占座举报限时释放）：其释放动作应复用本变更的结算器，不要另写一套释放逻辑。
- `ws-session-integrity`：依赖本变更的 `sender_role` 与身份类型参数。
- `public-repo-hygiene`：README 快速开始的改写由两边的任务共同完成（本变更给步骤，对方做整体重写），合并时以 `public-repo-hygiene` 为准。

**验收清单**

1. 空库按 README 步骤启动：迁移自动执行，应用启动成功，可以登录并完成一次预约。
2. `GET /seats/status?roomId=1` 返回的座位带楼层标识；`GET /chat/history/{roomId}` 返回的匿名消息 `isAnonymous` 为 `true`。
3. CI 上集成测试作业通过；登记清单覆盖全部自定义查询。
4. "取消"与"签到"各发 100 次并发：不存在"预约已取消而座位仍为使用中"的结果。
5. 让结算的第二条 UPDATE 抛异常：两条 UPDATE 都不生效。
6. 提交结束时间为一年后的预约：被拒绝。
7. 删除一个有活跃预约的用户：其座位立即变回可预约。
8. 管理员在聊天室发言后，库中该行 `sender_role` 为 `ADMIN` 且 `user_id` 为空。
9. 管理端预约检索带楼层条件：返回 200 且只含该楼层的预约。

## 已确认的取舍（2026-12-07）

- 删除用户时的数据：先结算活跃预约，再硬删，保持现有的级联删除。不做软删除。
- 单次预约时长：10 分钟 – 12 小时。
- Flyway 与演示数据：引入 Flyway；演示数据缩到 1 个管理员 + 2 个用户，口令随机且不写入 README。
