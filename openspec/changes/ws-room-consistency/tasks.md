# Tasks: ws-room-consistency

## 1. 实现修复

- [ ] 1.1 `WebSocketServer` 抽取 `reject()` 统一拒绝路径；`onClose` 增加"会话已注册"前置判断与空映射防御（1.5h）
      验证：拒绝场景（无 token/满员/重复加入）人数不变；单测覆盖守恒用例
- [ ] 1.2 WebSocket 单测骨架：直接构造 Session/会话表验证计数逻辑（1.5h）
      验证：加入-离开守恒、拒绝不扣减两类用例通过

## 2. 回归与部署

- [ ] 2.1 服务器部署，多浏览器手测四类拒绝 + 正常进出（1h）
      验证：proposal 验收 1-3 条留痕
- [ ] 2.2 观察 `chat_room.currentUser` 一日无负数后，决定 `fixNegativeUserCounts` 去留并归档（0.5h，观察期另计）
      验证：验收 4-5 条留痕
