# 设计评审索引与发现登记册（2026-12-06）

> **基线**：`main` @ `f600822e`（2026-11-02），工作区干净；公开远端 `origin/main` 停在 `21edf5cc`（2026-10-26），本地领先 17 个提交未推送。
> **范围**：后端 59 个主代码文件（4723 行）与 4 个测试文件（677 行）逐文件通读；建表脚本、CI、部署配置（Nginx / systemd 单元）核对；前端只做只读抽查（`request.js`、`router`、`websocket.js`、API 清单与若干 grep），**未逐行评审**。
> **标记**：`[代码]` 读源码直接确认 · `[线上]` 用无副作用的请求实测 · `[推断]` 由代码与已知机制推出、未实跑。
> ⚠️ 本文与下列变更含**尚未修复的安全问题细节**。修复上线前不要把本地提交推送到公开远端（见 `public-repo-hygiene`）。

## 1. 一页结论

- 这个项目的核心设计判断是对的：座位抢占用条件更新、预约靠"惰性结算 + 定时兜底"保证终态、LLM 只做语义层不做决策、Redis 的降级/从严取舍有书面理由。这些都有源码与压测证据。
- 但**正确性与安全性只覆盖了"出过事的那条路径"**。同一类问题在没出过事的地方原样存在：映射静默 null 只给出事的 SQL 补了别名；条件更新只保护了座位没保护预约；鉴权是"逐个路径登记"而非默认拒绝；身份只做了"验签"没做"命名空间区分"。
- 有 10 处问题可以被当场复现或已经在线上可见（A 级），其中 3 处与"安全加固"这个主打亮点直接冲突：明文密码进日志、改密校验可绕过、线上弱口令写在公开文档里。
- 工程流程在 10-26 之后断裂：13 个变更已上线但未归档，`openspec validate --all` 在当前 CLI（2.2.0）下 0 通过 / 21 失败，README 与建表脚本都已落后于代码。

## 2. 发现登记册

### A 级：会被当场复现，或已在线上可见

| ID | 现象 | 证据 | 归属变更 |
| --- | --- | --- | --- |
| S1 | 注册时把含明文密码的请求对象打印到标准输出（Lombok `@Data` 的 `toString` 含密码），systemd 默认把 stdout 送进 journal | `[代码]` `controller/UserController.java:87`、`service/UserService.java:50` | security-hygiene |
| S2 | 公开仓库的交接文档把线上地址、管理员演示口令、curl 登录模板写在一起；登录无失败锁定 | `[线上]` `origin/main` 的 `docs/DEVELOPMENT.md:12,58`、`README.md:76`、`openspec/config.yaml`；`[代码]` `UserController.java:33-53` | public-repo-hygiene |
| S3 | `PUT /user` 提交 `password` 字段会直接哈希入库，绕过 `/user/password` 的原密码复核；同一入口还能写入 `role`、`username` | `[代码]` `UserController.java:92-110` → `UserService.java:71-86` | security-hygiene |
| S4 | 管理员头像上传把带密码哈希的完整实体回写，`update()` 再次编码 → 原密码失效 | `[代码]` `AdminController.java:110-117`、`AdminService.java:110-126`、`JwtTokenUtils.java:119-154`（当前前端请求打不到该端点，见 S9） | security-hygiene |
| S5 | 上传接口被排除在鉴权之外：未登录即可上传、无类型校验、上限 100MB、整段 `synchronized` 加 `sleep`、失败仍返回成功地址 | `[代码]` `WebConfig.java:32`、`FileController.java:35-56`、`application.yml:35-37`；物证：种子数据里有 `.exe` 头像 `library_room.sql:67-75`；`[线上]` 当前 8 个上传文件均为 png | security-hygiene |
| S6 | 匿名消息落库始终带真实 `userId`/`name`，历史接口原样返回——匿名只在界面层生效 | `[代码]` `WebSocketServer.java:258-268`、`ChatMessageController.java:56-86` | security-hygiene（接口）+ ws-session-integrity（广播） |
| S7 | 注册不带密码时写入固定默认口令；管理员重置密码恒为同一口令 | `[代码]` `UserService.java:60-62,151` | security-hygiene |
| S8 | STOMP 死配置仍在：消息代理开着，`/ws-reservation` SockJS 端点通配 origin 对外开放，全仓无任何使用 | `[代码]` `WebSocketConfig.java:14,24-40` | security-hygiene |
| S9 | 头像地址在后端按自身视角拼成 `/files/...`，同源部署下只有 `/api/` 走反代 → 返回的是首页 HTML；管理端"更换头像"请求发往 `/admin/avatar`（缺 `/api` 前缀）被 Nginx 405 | `[线上]` 实测 `/files/<名>` 返回 `text/html`、`/api/files/<名>` 返回图片、`POST /admin/avatar` 返回 405；`[代码]` `ServerConfig.java:17-19`、`vue/src/views/admin/ProfileManagement.vue:17,158` | security-hygiene（后端）+ frontend-hardening（前端） |
| S10 | LLM 判定为 RESERVE 后直接执行写操作，没有二次确认；提示词是单条 user 消息，可被用户输入覆盖 | `[代码]` `AssistantService.java:117-128,194-209` | security-hygiene |

### B 级：结构性问题（治标不治本）

| ID | 现象 | 证据 | 归属变更 |
| --- | --- | --- | --- |
| I1 | 映射静默 null 的根因（未开下划线转驼峰）未除：`SeatDao` 4 条、`ChatMessageMapper` 2 条仍是 `select *`。可见后果：历史接口返回的 `isAnonymous` 为 null，页面刷新后匿名消息显示真实昵称 | `[代码]` `application.yml:40-42`、`SeatDao.java:15,18,38,43`、`ChatMessageMapper.xml:6,11`；`[推断]` `vue/src/views/chat/ChatRoom.vue:78` | integrity-root-fix |
| I2 | 条件更新只用于座位，预约侧 `updateStatus/checkIn/checkout` 无前置状态；"取消"与"签到"并发时会把座位留在 IN_USE 且无任何任务回收 | `[代码]` `ReservationDao.java:63-70`、`ReservationServiceImpl.java:157-214`；`[推断]` 竞态时序 | integrity-root-fix |
| I3 | 结算的两条 UPDATE（预约状态 + 座位状态）在读路径与定时任务里不在同一事务 | `[代码]` `ReservationServiceImpl.java:99-121,243-253,274-294` | integrity-root-fix |
| I4 | 预约时段没有服务端校验：`startTime`/`endTime` 仅非空，客户端可提交远期结束时间，签到后长期占座 | `[代码]` `entity/Reservation.java:20-30`、`ReservationServiceImpl.java:123-155` | integrity-root-fix |
| I5 | 同一用户并发抢不同座位可绕过"单活跃预约" | `[代码]` `ReservationServiceImpl.java:127-131` | reservation-uniqueness（已立项，0/6） |
| I6 | 删除用户级联删除预约与聊天记录，但不释放座位；举报表无外键留下悬空引用 | `[代码]` `UserService.java:88-91`、`library_room.sql`（reservation / chat_message 外键） | integrity-root-fix |
| I7 | 管理员 id 与用户 id 共用同一个 `userId` 上下文属性与 `chat_message.user_id` 列（外键指向 user）：管理员在聊天室 `@助手` 代约会以同编号用户的身份下单 | `[代码]` `JwtInterceptor.java:67-68`、`WebSocketServer.java:163-176,297-318`、`AssistantService.java:287-311`；`[推断]` 未实跑 | integrity-root-fix + ws-session-integrity |
| I8 | 管理端预约检索带 `floorNumber` 时引用不存在的列 `r.floor_number` → 500 | `[代码]` `ReservationMapper.xml:26-28` | integrity-root-fix |
| I9 | 建表脚本落后于代码（缺 `seat.features`、`chat_room.row_width`、`user.email`），`row_width` 全仓没有 DDL；无迁移工具，增量散落在 openspec 目录 | `[代码]` `library_room.sql` 对 `Seat.java:28-29`、`ChatRoom.java:33-34`、`User.java:36-37`、`openspec/changes/assistant-and-email-migration.sql` | integrity-root-fix |
| W1 | 被拒绝的连接在 `@OnClose` 仍扣减人数；人数持久化在库里，重启后只增不减；两处补丁（SQL 钳到 0、启动修负数）都在治症状 | `[代码]` `WebSocketServer.java:217-233`、`ChatRoomMapper.xml:4-12`、`ChatRoomService.java:24-30` | ws-session-integrity |
| W2 | 多线程对同一会话阻塞写（广播线程、定时线程、助手线程池），只捕获 IOException；并发写会抛 IllegalStateException 中断循环，后面的会话收不到该消息 | `[代码]` `WebSocketServer.java:346-357,413-452`；`[推断]` 容器行为 | ws-session-integrity |
| W3 | 聊天消息无长度、空白校验，无每连接频率限制（HTTP 限流明确排除了 WS 路径） | `[代码]` `WebSocketServer.java:241-281`、`RateLimiterConfig.java:26` | ws-session-integrity |
| W4 | "预约是否有效"在 WS 与 Service 各有一份实现，规则会漂移 | `[代码]` `WebSocketServer.java:205-215` 对 `ReservationServiceImpl.java:46-94` | ws-session-integrity |
| W5 | README 宣称"持有效预约才能进**对应楼层**的聊天室"，实现只校验"有任意有效预约" | `[代码]` `WebSocketServer.java:151-156`、`README.md:5` | 不改代码；README 的说法改成与实现一致（public-repo-hygiene）。已决定不做楼层限制 |
| W6 | 每分钟对每个在线连接查一次库 | `[代码]` `WebSocketServer.java:362-408` | 暂不处理（P2） |
| A1 | 助手被判定为"按特征查座"但没抽出特征时，把整层座位（含占用）当作空座报出；Javadoc 写"解析失败重试一次"，代码没有重试；LLM 调用不检查 HTTP 状态 | `[代码]` `AssistantService.java:31,102-107,137-143,181-184` | security-hygiene |
| L1 | 分层不一致：三种 Service 风格并存；举报逻辑整段写在控制器里直连 DAO；控制器与 WS 直连 DAO | `[代码]` `FeedbackController.java:36-151`、`ReservationController.java:24-26,118`、`WebSocketServer.java:80-94` | 暂不处理（P2） |
| L2 | 返回结构不一致：部分端点返回 `Result`，部分返回裸 `PageInfo`/实体/数组；`Result.success(String)` 把文案放进 `data`；业务状态靠 `msg` 里的英文哨兵串传递 | `[代码]` `ReservationController.java:144-152`、`SeatController.java:44-58`、`Result.java:18-23,56-59`、`ReservationServiceImpl.java:48-89` | 暂不处理（P2） |
| L3 | 鉴权按路径逐条登记，新增控制器默认不设防（注释里记录过一次因此裸奔的事故）；管理端判定用 `uri.contains("/admin")` 子串匹配 | `[代码]` `WebConfig.java:17-40`、`JwtInterceptor.java:51-52` | security-hygiene |
| L4 | 错误语义三套并存：业务错误 200 + `-1`、认证 401、限流 429；权限不足是 200；未知异常文案带类名拼写错误 | `[代码]` `GlobalExceptionHandler.java:22-42`、`JwtInterceptor.java:52-64` | 暂不处理（P2） |
| L5 | 死代码与死字段：WS 的 `sessionMap`/`userMap`、`user.chat`、`seat.user_id`、指向不存在表 `user_activity` 的统计方法、未被前端引用的 9 个端点 | `[代码]` `WebSocketServer.java:64-65`、`UserDao.java:40`；`[代码]` 前端 API 清单比对 | ws-session-integrity + security-hygiene |

### C 级：工程素养信号

| ID | 现象 | 证据 | 归属变更 |
| --- | --- | --- | --- |
| E1 | 41 个用例全部是对 DAO 打桩的 Mockito 单测：没有一条碰真实数据库、SQL、MVC 或 WebSocket。项目史上最贵的一类 bug（映射静默 null）这套测试结构上发现不了 | `[代码]` `src/test/java/**`、`.github/workflows/ci.yml:11`（"MySQL 容器待引入"） | integrity-root-fix |
| E2 | 代码卫生：5 处 `System.out.println`、限流配置类双注解与过期注释、助手类里内联全限定名与未格式化的行、`Params` 大杂烩参数对象、全量字段注入 | `[代码]` `SeatController.java:30`、`RateLimiterConfig.java:15-16`、`RateLimiterInterceptor.java:15,31`、`AssistantService.java:95-100,117`、`entity/Params.java` | security-hygiene（顺带） |
| E3 | 配置走三套机制：yml 占位符、代码里 `System.getenv`、yml 的 `@Value` | `[代码]` `RateLimiterInterceptor.java:24-26`、`AssistantService.java:133` | 暂不处理（P2） |
| E4 | 前端：无 ESLint，76 处 `console.log`/`debugger`，最大单文件组件 1029 行；Vue 2.6 / Element UI 2.15 均已停止维护 | `[代码]` `vue/package.json`、grep 计数 | frontend-hardening |
| E5 | 压测：调优前后同时改了限流阈值与连接池两个变量；压测客户端与被测服务同机；每档只跑一次 | `[代码]` `docs/benchmark-2026-10-26-load.md:3-4,13-14,33-34` | 暂不处理（P2） |
| E6 | 2025 年提交信息口语化且有重复（"服了，总目录的git在这里"等） | `[git]` `git log` | 不改写（见待拍板 6） |
| P1 | Spring Boot 2.7.14（OSS 支持已于 2023-11 结束）；`mybatis-spring-boot-starter 1.3.2`、连接驱动 8.0.13、hutool 5.3.7 均为旧版；`poi-ooxml` 与 `starter-aop` 未被使用；限流依赖是第三方转包的 `com.revinate:guava-rate-limiter` | `[代码]` `pom.xml:8,29,34,55,59,63,77` | 不升级框架与依赖（已决定）；只做依赖清理（security-hygiene 任务 4.5） |
| P2 | `allow-circular-references: true`（用开关掩盖循环依赖） | `[代码]` `application.yml:18` | 暂不处理（P2） |
| P3 | 无 actuator/健康检查；线上仅 HTTP、无安全响应头、暴露 Nginx 版本号 | `[线上]` 响应头实测；`application.yml` | 不上 HTTPS（已决定）；健康检查与安全响应头未立变更（P2） |
| E7 | CI 只跑单测与前端构建：无 lint、无集成测试、无覆盖率、无依赖漏洞扫描 | `[代码]` `.github/workflows/ci.yml` | integrity-root-fix + frontend-hardening |

### D 级：文档与流程

| ID | 现象 | 证据 | 归属变更 |
| --- | --- | --- | --- |
| D1 | README 与现状不符：测试数（写 25，实际 41）、技术栈表缺 Redis/LLM、Roadmap 有重复条目和一条属于其它项目的条目、环境变量表缺 Redis/LLM/限流；`docs/architecture.md` 存在但 README 未链接；无截图 | `[代码]` `README.md:22-31,70-95` | public-repo-hygiene + frontend-hardening |
| D2 | 交接文档停在 10-26（7 表/9 控制器/50 QPS/13+5 用例、助手仍是"草稿"），且公开版本含线上地址、口令、个人路径与求职/交接说明 | `[代码]` `docs/DEVELOPMENT.md:5,12,15,115,118-119,162-172` | public-repo-hygiene |
| D3 | OpenSpec：主规格缺 `## Purpose`，15 个在途变更用中文 `## 新增需求` 而非 `## ADDED Requirements`，当前 CLI 校验 0 通过 / 21 失败；6 个变更任务全勾但未归档，4 个任务全空却已上线 | `[代码]` `openspec validate --all`、各 `tasks.md` 勾选统计 | public-repo-hygiene |
| D4 | 本地领先公开远端 17 个提交 | `[git]` `git status -sb` | public-repo-hygiene |

### E 级：核实成立的亮点（及讲述边界）

| ID | 亮点 | 证据 | 别说过头 |
| --- | --- | --- | --- |
| H1 | 座位抢占用带前置状态的单条 UPDATE，以影响行数裁决；先抢座后插预约，插入失败整体回滚 | `[代码]` `SeatDao.java:31-32`、`ReservationServiceImpl.java:139-149`；`docs/benchmark-2026-10-26-load.md` | 只证明"同一座位不超卖"；"同一用户只有一个活跃预约"仍未保证（I5） |
| H2 | 终态保证：读路径惰性结算保证新鲜 + 60 秒双扫描兜底；释放座位带前置状态，不覆盖管理员禁用 | `[代码]` `ReservationServiceImpl.java:46-121,274-294` | 保证的是"预约必达终态"；"座位占用态 ⟺ 存在对应活跃预约"尚未被事务与前置条件保护（I2、I3） |
| H3 | 认证链：密钥未配置拒绝启动、token 握手、身份服务端反查、`@AdminOnly` + 数据范围规则 | `[代码]` `JwtTokenUtils.java:60-66`、`WebSocketServer.java:100-157`、`JwtInterceptor.java:57-64`、`ReservationController.java:178-183` | 账号写路径与暴露面没跟上（S1、S3、S5、S6、S7） |
| H4 | Redis 用法有明确取舍：缓存故障降级直查、验证码故障拒绝登录、举报限频故障放行、助手限频故障拒绝，且都写了理由 | `[代码]` `JwtTokenUtils.java:136-154`、`UserController.java:38-50`、`FeedbackController.java:62-71`、`AssistantService.java:73-83` | — |
| H5 | LLM 只做意图与槽位抽取，座位判断全走确定性规则；写操作意图有正则直达通道；留了不联网的路由测试接缝 | `[代码]` `AssistantService.java:93-100,157-164` | LLM 判定的 RESERVE 仍会无确认执行（S10）；助手有报错答案的分支（A1） |
| H6 | 限流快速失败返回 429、阈值与连接池可配置；参数校验注解 + 友好报错 | `[代码]` `RateLimiterInterceptor.java:36-41`、`application.yml:15,46-47` | 全局单桶，没有维度（单用户可耗尽全站额度） |
| H7 | 部署与交接文档质量高：反代拓扑、密钥注入、专用库账号、踩坑档案每条带教训 | `[代码]` `docs/DEVELOPMENT.md` | 放错了地方（D2） |
| H8 | 产品联动设计有记忆点：座位预约驱动聊天室准入，管理员豁免 | `README.md:5` | 讲的时候说"持有效预约就能进聊天室"，不要说"对应楼层"（W5） |

## 3. 核实过、不是问题的事项

- 模板中没有任何 `v-html`，聊天内容走插值渲染，存储型 XSS 风险低。`[代码]`
- 登录响应、用户列表、管理员查询都不回传密码哈希。`[代码]` `UserService.java:116`、`UserController.java:117,125`、`AdminController.java:73,84`
- 预约的 `userId` 由服务端从 token 覆盖，不能替他人下单；取消/签到/退座的归属校验已落地。`[代码]` `ReservationController.java:47`、`ReservationServiceImpl.java:164-168`
- WS 消息身份取自服务端会话，客户端伪造的 `userId`/`username` 被忽略。`[代码]` `WebSocketServer.java:245-250`
- 上传文件名带时间戳前缀拼接，`../` 无法逃逸上传目录（修复后此点不再相关）。`[代码]` `FileController.java:48`
- 后端只监听回环地址、Redis 设了口令且仅本机监听、数据库使用专用账号。`[代码]` systemd 单元、`docs/DEVELOPMENT.md:63-71`
- Nginx 访问日志当前没有带 token 的请求行（WS 握手把 token 放在 URL 里，机制上会被默认日志格式记录，目前未发生）。`[线上]` 计数 0

## 4. 整改路线与变更对应

| 变更 | 级别 | 估时 | 收编的发现 |
| --- | --- | --- | --- |
| `public-repo-hygiene` | P0（其中"更换线上口令"应立刻做） | 1 天 | S2、W5、D1、D2、D3、D4 |
| `security-hygiene` | P0 | 3 天 | S1、S3、S4、S5、S6（接口）、S7、S8、S9（后端）、S10、A1、L3、L5（部分）、E2 |
| `integrity-root-fix` | P1 | 3.5 天 | I1、I2、I3、I4、I6、I7、I8、I9、E1、E7（集成测试） |
| `ws-session-integrity` | P1（收编 `ws-room-consistency`） | 3 天 | W1、W2、W3、W4、S6（广播）、I7（WS 侧）、L5（WS 部分） |
| `frontend-hardening` | P1（移交前端实施） | 3 天 | S9（前端）、E4、D1（截图），以及上述后端变更要求的前端接线 |
| 已决定不做 | — | — | P1（升级框架与依赖）、P3（HTTPS）、改写 git 历史 |
| 暂不处理 | P2 | — | W6、L1、L2、L4、E3、E5；I5 已有 `reservation-uniqueness` |

**发布顺序约束**（踩过的"接线缺口"教训：前后端必须端点级一起验）：

```text
public-repo-hygiene ──（文档与流程，可随时；口令轮换立刻）
frontend-hardening 切片 A ── 上传请求带 token 头：可先行，兼容旧后端
          │
          ▼
security-hygiene ── 上传鉴权依赖切片 A 已发布
          │
          ▼
integrity-root-fix ── 依赖 security-hygiene 已合入（共同改 UserService / ChatMessage）
          │
          ▼
ws-session-integrity ── 依赖 integrity-root-fix（消息发送者类型字段）
          │
          ▼
frontend-hardening 切片 B ── 头像上传修复：必须在 security-hygiene 之后（否则修好即触发 S4）
frontend-hardening 切片 C ── 匿名/角色/协议适配：必须在 ws-session-integrity 之后
```

## 5. 决策记录

| # | 事项 | 结论 | 状态 |
| --- | --- | --- | --- |
| 1 | 线上账号的口令 | 用文档里的旧口令实测，4 个管理员账号当时全部可以登录；已于 2026-12-07 凌晨逐个更换并验证。其余仍可用的公开口令账号待处理（`public-repo-hygiene` 任务 1.1、1.4） | 部分完成 |
| 2 | 聊天室准入是否要求"预约楼层 = 房间楼层" | 不要求。README 的说法改为"持有效预约即可进入聊天室" | 已定（2026-12-06） |
| 3 | 删除用户时的数据 | 先结算活跃预约，再硬删，保持现有的级联删除 | 已定（2026-12-07） |
| 4 | 单次预约时长 | 10 分钟 – 12 小时。前端选择器是半小时步进，服务端下限留了余量；闭馆时间限制继续暂缓 | 默认执行 |
| 5 | 是否引入 Flyway，演示数据留多少 | 引入；演示数据缩到 1 个管理员 + 2 个用户，口令随机且不写入 README | 已定（2026-12-07） |
| 6 | 公开仓库的 git 历史 | 不改写，靠更换口令解决 | 已定（2026-12-06） |
| 7 | 是否升级到 Spring Boot 3 并刷新依赖 | 不升级。Spring Boot 2.7 的开源支持已于 2023-11 结束，之后的安全补丁拿不到，这是已知并接受的限制 | 已定（2026-12-06） |
| 8 | 是否上 HTTPS | 不上。纯 IP 签发不了公信证书；站点继续以明文 HTTP 提供服务，账号口令在网络上可被窃听，这是已知并接受的限制 | 已定（2026-12-06） |

## 6. 未核实项与后续建议

- I2、I7、W2、I1 的"可见后果"是按代码与容器/框架已知行为推出的时序与映射结论，没有在生产或演示库上复现。对应变更的验收任务里各有一条并发或映射用例，实施时以用例结果为准。
- 前端只抽查了与后端接线相关的部分。`frontend-hardening` 的第一个任务就是全量走查并补充发现，本登记册不构成前端的完整评审。
- 从仓库的建表脚本启动会因缺列而失败这一点，是由实体字段与通用 Mapper 的列清单推出的，未实际启动验证；Flyway 基线的验收任务覆盖它。
