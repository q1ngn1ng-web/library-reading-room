# Proposal: reservation-uniqueness（同一用户唯一活跃预约的并发兜底）【草案，待确认】

> 状态：带教走查（2026-10-27）发现，proposal 已写、未实现。实现前需用户确认细节。

## 为什么

"一个用户同时只能持有一个活跃预约"当前只靠应用层 check-then-act：`reserve()` 先 `findCurrentByUserId`（status in (1,5) 取最新一条）判断，再插入。座位维度已用条件更新防超卖（reservation-integrity-redis 已验收），但**用户维度存在竞态窗口**：

```
请求A（预约座位7）            请求B（预约座位8）
t1  findCurrentByUserId → null
t2                            findCurrentByUserId → null   ← 都通过
t3  tryUpdateStatus(座位7) 成功
t4                            tryUpdateStatus(座位8) 成功   ← 不同座位，条件更新都放行
t5  insert A
t6                            insert B                     ← 用户同时持有两个活跃预约
```

后果：联动机制语义被破坏（一个用户可进多个楼层聊天室）、`findCurrentByUserId` 只取最新一条导致另一条成为"影子预约"（永远占着座位、不可取消入口指向它时行为不定）。

## 改什么（设计定稿时三选一）

- **方案 A（推荐，DB 兜底）**：`reservation` 表加活跃标记列 `active_flag`（应用写入：status∈{1,5} 置 1、进终态置 NULL），`UNIQUE KEY uk_user_active (user_id, active_flag)`——MySQL 唯一索引对 NULL 不去重，历史终态记录不受影响；插入并发重复时被约束拒绝，事务回滚连带座位抢占回退。迁移脚本需先清理存量双活跃数据。
- **方案 B（最小改动）**：应用内 per-user 串行化（如 Guava Striped<Lock> 按 userId 分段加锁包住 reserve），单实例有效。
- **方案 C（演进项）**：Redis `SET user:{id} NX EX` 分布式锁，多实例阶段再上。

统一要求：无论哪个方案，"并发第二个请求"必须得到与"已有活跃预约"一致的友好业务拒绝，而非 500。

## 非目标

- 不改"单活跃预约"业务语义、不做多时段/多座位预约
- 不做预约时段重叠校验（单活跃预约下天然无重叠，与 05 文档口径一致）
- 不顺带改 seat 维度逻辑（已验收，保持原样）

## 验收

1. 并发回归：同一用户对不同座位并发发起 10 个预约请求，最终至多 1 个成功且业务提示友好；对应座位全部保持/回到 AVAILABLE
2. 正常路径无感：单用户串行预约→签到→退座→再预约全流程通过
3. 历史数据：迁移后库内不存在同 user_id 的双活跃预约；既有单测全绿 + 新增并发兜底用例
4. 终态保证不被破坏：取消/超时/退座后 active_flag 置 NULL，用户可再次预约
