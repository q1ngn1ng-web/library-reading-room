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
- [x] 1.5 真实调用验收（2026-10-31，阿里云百炼 deepseek-v4.1-flash-1017，免费额度 1M）：
      已实测——QUERY_SEATS（"3楼还有空座吗"→真实空座口径回复）、QUERY_QUIET（"1楼旁边没人的位置"→10 个安静座，排除本人刚预约座位）、限频 60s 实拦、联动准入建连；无 key 降级在单测覆盖。代约与公告问法留待二期
      验证：E2E WebSocket 实测留痕（见交付记录）
