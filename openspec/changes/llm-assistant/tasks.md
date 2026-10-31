# Tasks: llm-assistant

> 执行顺序即依赖顺序；4 之前不需要 API key。

- [x] 1.1 `seat` 表加 `features` 列 + 存量按 number 规则预标（SQL 迁移，幂等）+ 实体字段（1h）
      验证：迁移重复执行不报错；管理端可编辑座位属性
- [x] 1.2 规则查询层：`SeatDao.findQuietSeats`（NOT EXISTS 邻座占用）+ `findByFeature` + Service 封装 + 单测（1.5h）
      验证：单测覆盖"邻座占用/空闲/边界座位"三类
- [x] 1.3 LLM 客户端：OpenAI 兼容 chat 调用（RestTemplate）+ JSON 意图解析（重试 1 次+降级）+ 环境变量配置、无 key 降级（2h）
      验证：单测——非法 JSON 降级、intent 路由正确；无 key 时助手下线提示
- [x] 1.4 聊天室接入：`@助手` 触发、助手身份与落库、60s 限频、前端消息样式（1.5h）
      验证：真实聊天室发问全流程
- [ ] 1.5 真实调用验收（**需用户提供 LLM_API_KEY**）：design.md 验收 1-4 逐项实测留痕，归档（1h）
      验证：五类问法（空座/靠窗/安静/代约/公告）+ 无 key 降级实测
