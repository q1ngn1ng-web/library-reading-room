# Design: llm-assistant（聊天室 LLM 智能助手）

> 2026-10-28 细化。核心决策：**LLM 只做语义层（意图理解+槽位抽取），座位的一切判断走确定性规则**——与作者 Trainer 项目的"LLM 语义层、规则做决策"哲学一致。"靠窗""身边没人"不交给模型判断。

## 1. "靠窗 / 身边没人"的解法：结构化属性 + 规则查询

| 用户说法 | 判断方 | 实现 |
| --- | --- | --- |
| "靠窗的位置" | **数据，不是 AI** | `seat` 表加 `features` 列（`WINDOW`/`AISLE`/`POWER`），按楼层实际布局一次标注（每排两端为靠窗），管理端座位管理可改；AI 只是查询入口 |
| "身边没有人的位置"（安静座） | **规则，不是 AI** | 同层 `number±1` 的相邻座位 status 均为 AVAILABLE——`SeatDao.findQuietSeats(roomId)` 用 NOT EXISTS 子查询，纯 SQL |
| "3 楼还有空座吗" | 规则 | 现有 `getSeatsByRoom` 过滤 status=0 |

这样"麻烦"从"让 AI 猜物理布局"（不可靠、不可验证）变成"把物理布局标注一次"（一次投入，永久可用），且每条查询结果都可解释、可单测。

## 2. LLM 接入层（修正原 proposal 的技术选型）

- **一期手写 OpenAI 兼容协议客户端**（基于 Spring 自带 RestTemplate，零新依赖）：DeepSeek/Qwen 均兼容 OpenAI chat 协议。不引 Spring AI——服务器 Maven 拉新依赖树风险大、超出本科复杂度约束；接口留抽象，二期可平滑迁移。
- **单轮两段式**：用户消息 → LLM 输出严格 JSON `{intent, slots}`（prompt 内嵌 Schema，非法输出重试 1 次后降级固定话术）→ 代码路由到工具函数 → **模板化回复**（一期不让 LLM 二次润色：省 token、答案确定性可控）。
- intent 枚举：`QUERY_SEATS`（带 slots: floor, feature?）、`QUERY_QUIET`（floor）、`RESERVE`（seatId/floor+number, start, end）、`QUERY_NOTICE`、`CHITCHAT`（固定话术引导）。
- 工具函数全部薄封装现有 Service：`getSeatsByRoom`、`findQuietSeats`、`reserve`（复用 ReservationServiceImpl.reserve，天然吃条件更新防超卖与单活跃预约约束）、`findTop3`。

## 3. 接入与防线

- 入口：聊天室消息 `@助手` 前缀触发；助手身份 userId=0、name=[助手]，回复广播同房间，消息落 `chat_message`（type='assistant'）。
- 防滥用：联动准入天然保证（无有效预约进不了聊天室）+ 每用户 60s 限频（复用 Redis SETNX 模式）。
- 配置：`LLM_API_KEY / LLM_BASE_URL / LLM_MODEL` 环境变量；**无 key 时助手自动下线**（提示"助手未启用"），聊天室其他功能零影响（降级路径）。
- 预约类回答必须复述服务端返回的真实结果（成功给座位号，失败给原因），助手不得编造座位状态。

## 4. 前置与验收

- 前置任务：seat.features 迁移 + 存量标注（SQL 按 number 规则预标 + 管理端可改）。
- 验收：①"3 楼有空座吗"返回真实空座；②"3 楼有靠窗的吗"只返回 WINDOW 座位；③"帮我找个旁边没人的位置"返回安静座；④"帮我约 3 楼 17 号"产生真实预约（受防超卖约束）；⑤无 key 时聊天室正常、助手提示未启用；⑥单测覆盖 intent 解析失败降级与安静座 SQL。
- **阻塞项**：需要用户提供 `LLM_API_KEY`（DeepSeek/Qwen 任一，充值 10 元足够开发验收）才能做真实调用验收。
