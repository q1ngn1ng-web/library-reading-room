# Tasks: access-control

> 每个任务 ≤2h 粒度；实现类任务附验证方式。

## 1. 规格与设计定稿

- [x] 1.1 确认路线 A（路径收敛）或 B（注解校验），写入 design.md（0.5h）
- [x] 1.2 确认管理员是否需要代操作预约（默认不放开）（0.5h）

## 2. 预约归属校验

- [x] 2.1 `ReservationServiceImpl.cancel/checkIn/checkout` 增加 userId 归属校验；Controller 把 `request.getAttribute("userId")` 传入 Service（1h）
      验证：用户 B token 操作用户 A 预约返回"无权操作他人预约"；单测 3 用例（cancel/checkIn/checkout 各一）
- [x] 2.2 前端预约历史/当前预约页回归（确认正常路径无感知）（0.5h）
      验证：本人预约的取消/签到/退座全流程手测通过

## 3. 管理接口角色矩阵

- [x] 3.1 按定稿路线实施 `/user` 增删改+重置密码、`/seats` 写、`/chatRoom` 写、`/notice` 写、`/chat` 删改的 admin 强制（2h）
      验证：user token 调用六类接口全部被拒（curl 逐条留痕）
- [x] 3.2 管理端页面回归（用户管理/座位管理/聊天室管理/公告管理/消息删除）（1h）
      验证：admin token 走查五组页面功能正常

## 4. 回归与归档

- [x] 4.1 全量单测 + CI 绿（0.5h）
      验证：`mvn test` 通过、GitHub Actions 通过
- [ ] 4.2 验收清单逐项实测留痕（越权 curl 六例已过；管理端页面与归属测试待用户实测），归档变更（0.5h）
      验证：proposal 验收 4 条全部勾选并附证据
