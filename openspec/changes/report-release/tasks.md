# Tasks: report-release

- [ ] 1.1 迁移：seat_report 表 + ReservationStatus 加 REPORT_RELEASED(8)（0.5h）
      验证：迁移幂等；既有终态测试全绿
- [ ] 1.2 后端：POST /reports（限频+校验占用态）、POST /reports/{id}/confirm（归属+窗口校验）、定时扫描释放（1.5h）
      验证：单测——确认驳回/超时释放/重复举报拒绝
- [ ] 1.3 前端：座位详情弹窗"举报占座"按钮 + 全局确认弹窗组件（1h）
      验证：双端 E2E
- [ ] 1.4 部署 + 验收留痕归档（0.5h）
