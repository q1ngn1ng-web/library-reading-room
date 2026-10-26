# Proposal: access-control（预约归属校验与管理接口角色矩阵）【草案，待确认】

> 状态：带教走查（2026-10-27）发现的存量越权缺口，proposal 已写、未实现。实现前需用户确认细节。

## 为什么

当前鉴权只有两层：JWT 验签（证明"你是谁"）+ `/admin/**` 路径前缀（管理端入口）。走查发现三类"登录即可为"的越权：

1. **预约操作无归属校验**：`ReservationController.cancel/checkIn/checkout` 接受任意 `reservationId`，不校验该预约是否属于当前登录用户（控制器注释也自认 "For security, we could also check..."）。任何登录用户可以取消/签到/退座**他人**的预约，直接破坏联动机制的信任基础。
2. **管理写接口散落在非 /admin 路径**：`DELETE /user/{id}`、`PUT /user/{id}/password`（重置密码）、`GET /user`（全量用户列表）、`POST/PUT/DELETE /seats/**`、`POST/DELETE /chatRoom/**`、`POST/DELETE /notice/**` 都是管理操作，但路径不在 `/admin/**` 下，`JwtInterceptor` 对它们只验登录不验角色——**普通用户 token 可重置任意用户密码、删除任何用户**。
3. **聊天消息写接口无角色区分**：`DELETE /chat/{id}`（删除违规消息）、`PUT /chat/{id}`、`POST /chat/{id}` 任何登录用户可调用。

前端管理页只影响"正常用户怎么用"，不影响攻击者直接调接口——必须在服务端收口。

## 改什么

- **预约归属**：`cancel/checkIn/checkout` 在 Service 层校验 `reservation.userId == 当前请求 userId`，不匹配返回业务错误；管理员代操作是否放开由设计定稿（默认不放开，走"整层禁用/单座禁用"既有通道）。
- **角色矩阵**：管理写接口收敛或强制 admin——两条路线设计定稿时二选一：
  - A. 路径收敛：管理接口迁入 `/admin/**` 前缀（前端同步改），拦截器既有 `/admin` 强制 admin 逻辑自动生效；
  - B. 注解标记：新增 `@AdminOnly` 注解 + 拦截器/AOP 校验，路径不动。
- **聊天消息管理**：`DELETE/PUT /chat/{id}` 限 admin（路线 A/B 同上）；`POST /chat/{id}` 若前端已不使用则直接下线。
- 前端 `request.js` 无需改动（X-Role 头本就发送，但服务端从不信任它——角色一律以 token claim 为准）。

## 非目标

- 不引入 Spring Security 框架本体（维持自研拦截器体系，与 auth-token 规格一致）
- 不做接口级权限粒度（如"只读管理员/运营管理员"分权），当前只有 user/admin 两角色
- 不改 WebSocket 侧鉴权（ws-auth 规格已覆盖）

## 验收

1. 用户 A 携带自己的 token 取消/签到/退座用户 B 的预约：全部被拒且返回明确的业务错误
2. 普通用户 token 调用 `DELETE /user/{id}`、`PUT /user/{id}/password`、`POST /seats`、`DELETE /chatRoom/{id}`、`POST /notice`、`DELETE /chat/{id}`：全部 403/业务拒绝
3. admin token 走管理端全部页面（用户管理/座位管理/聊天室管理/公告/消息删除）回归通过
4. 既有单测全绿；新增越权拒绝的单测（预约归属 ≥3 用例）
