# Proposal: seat-map-reactivity（座位图响应式修复：首载不显示与操作后状态不刷新）

> 状态：用户实测（2026-10-27）报告两个前端缺陷，根因已定位到同一处，proposal 与实现同一变更完成（用户已授权"写需求再去写代码"）。

## 为什么

用户线上实测报告两个现象：

1. **首次点击某楼层，座位图不显示**；切到别的楼层再切回来，座位才出现。
2. **预约成功后，座位图上该座位的状态不立即更新**（仍显示可预约），切层往返后才刷新。

根因同源，均为 Vue 2 响应式系统的已知边界（`vue/src/store/modules/seat.js`）：

- `SET_FLOOR_SEATS` 用 `state.floors[floorNumber] = seats` **向响应式对象添加新属性**——Vue 2 无法侦测，视图不更新；之后切换楼层触发的 `SET_CURRENT_FLOOR` 是响应式变更，重渲染时数据已在，才"补显"（现象 2 的切层后才显示）。
- `UPDATE_SEAT` 用 `state.floors[floorNumber][seatIndex] = {...}` **数组下标赋值**替换元素——Vue 2 同样不侦测，视图不更新（现象 1）。
- 附带缺陷：`UPDATE_SEAT` 按 `seat.seatNumber` 匹配，而后端 `/seats/status` 返回的字段名是 `number`——匹配恒不命中，即使响应式正常也是静默 no-op。

## 改什么

- `SET_FLOOR_SEATS`：入座数据统一规格化（补 `seatNumber = seat.number`）后用 `Vue.set(state.floors, floorNumber, seats)` 写入。
- `UPDATE_SEAT`：匹配改为 `Number(seat.seatNumber) === Number(seatNumber)`；替换用 `Vue.set(数组, 下标, 新对象)`。
- 纯前端变更，后端不动。

## 非目标

- 不做座位状态的跨用户实时推送（独立变更 seat-status-live-push，proposal 已在档）
- 不重做座位图视觉（维持现有 Element UI 风格）
- 不引入 Vue 3 迁移

## 验收

1. 首次进入预约页：默认楼层座位图立即显示；首次点击任意未加载过的楼层，座位图立即显示（无需切层往返）
2. 预约成功：该座位立即变为"已预约"色；签到→"使用中"；取消/退座→"可预约"，全部无需刷新或切层
3. 其他楼层状态显示与修复前一致（回归：楼层切换、图例、详情弹窗字段正常）
