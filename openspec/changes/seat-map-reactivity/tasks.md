# Tasks: seat-map-reactivity

- [ ] 1.1 `store/modules/seat.js`：`SET_FLOOR_SEATS` 改为规格化 + `Vue.set`；`UPDATE_SEAT` 修匹配字段 + `Vue.set` 下标替换（1h）
      验证：npm run build 通过；线上手测验收 1-3 条
- [ ] 1.2 回归检查依赖 `seatNumber` 的 getter（occupiedSeat/reservedSeat）与详情弹窗字段（0.5h）
      验证：预约→签到→退座全流程界面状态正确
- [ ] 1.3 验收留痕并归档（0.5h）
      验证：proposal 验收 3 条在 http://124.223.80.145 逐项确认
