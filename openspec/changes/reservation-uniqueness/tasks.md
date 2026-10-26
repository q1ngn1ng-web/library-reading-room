# Tasks: reservation-uniqueness

## 1. 设计定稿

- [ ] 1.1 三方案（A 唯一索引兜底 / B per-user 锁 / C Redis 锁）定稿并写 design.md，含存量数据迁移方案（1h）
      验证：design.md 说明选型理由与回滚方式

## 2. 实现（按方案 A 展开；选 B/C 时任务结构对应调整）

- [ ] 2.1 存量检查与迁移：确认无同 user 双活跃数据；加列 + 唯一索引 + 既有行回填（1.5h）
      验证：迁移 SQL 在演示库执行成功，重复执行幂等
- [ ] 2.2 写路径联动：insert 时置 active_flag，cancel/checkIn/checkout/settleReservation 进终态时置 NULL（1.5h）
      验证：单测——终态迁移后可再次预约
- [ ] 2.3 并发兜底用例与友好错误（1h）
      验证：并发 10 请求至多 1 成功，其余得到"最多只能预约一个座位"同级业务提示，无 500

## 3. 回归与归档

- [ ] 3.1 服务器部署回归：正常预约/签到/退座/超时全流程 + 整层禁用联动（1h）
      验证：proposal 验收 1-4 条逐项留痕
- [ ] 4.1 全量单测 + CI 绿，归档变更（0.5h）
      验证：`mvn test` 与 GitHub Actions 通过
