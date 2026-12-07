# Design

动机见 `proposal.md` 的 Why，行为约束见 `specs/repo-public-surface/spec.md`。

## Context

- 远端 `origin/main` 停在 2026-10-26 的 `21edf5cc`；本地 `main` 领先 17 个提交。公开可见的是旧版本。
- 含线上地址的已跟踪文件：`docs/DEVELOPMENT.md`、`docs/benchmark-2026-10-26.md`、`openspec/config.yaml`、`openspec/changes/archive/2026-10-26-security-hardening/change/`（提案与任务）、`openspec/changes/archive/2026-10-26-reservation-integrity-redis/change/proposal.md`、`openspec/changes/seat-map-reactivity/tasks.md`。
- OpenSpec CLI 现在是 2.2.0。项目里的规格是按旧版的写法写的：增量头是中文的 `## 新增需求`，场景标签是 `当` / `则`。新版的校验只认 `## ADDED Requirements` 与 `WHEN` / `THEN`，并要求主规格有 `## Purpose`。`openspec/config.yaml` 里的规则键写的是 `spec`，CLI 期望的是 `specs`，所以那条规则一直没有生效。
- 已上线但未归档的变更：任务全勾的 6 个（`assistant-page`、`assistant-v2`、`assistant-v3`、`auth-expiry-autologout`、`home-workbench`、`llm-assistant`）；任务全空但功能已上线的 4 个（`user-sidebar-expansion`、`ui-visual-polish`、`seat-map-reactivity`、`booking-duration-ux`）。

## Goals / Non-Goals

**Goals**

- 公开仓库读起来像一个工程项目的说明，而不是一份内部交接单。
- 规格库重新成为可以信任的"需求真源"。

**Non-Goals**

- 不重新评审已有规格的内容是否合理，只修格式与归档状态。

## Decisions

### D1 交接文档拆分，而不是删除

- **选择**：`docs/DEVELOPMENT.md` 拆成两份。公开版保留：系统概览、本地启动、架构决策、踩坑档案（每条的"现象 → 根因 → 教训"）。私有版带走：三地同步流程、运维手册与服务器命令、密钥文件位置、服务器与个人路径、面向后续开发会话的说明、所有与求职有关的表述。
- **理由**：这份文档的"踩坑档案"部分是整个仓库里最能体现工程素养的内容，删掉可惜。给它减分的是三类东西：生产细节、给 AI 会话看的交接说明、求职相关的表述。三类都可以剥离。
- **私有版放哪**：与面试材料同级的私有位置（仓库之外、不在服务器上任何被 Nginx 托管的目录下）。

### D2 口令轮换优先于清洗历史

- **选择**：先换口令，再清理文档；历史默认不改写。
- **理由**：清洗历史需要强推，会让已有的克隆失效，而且无法保证没有人克隆过。反过来，只要口令换了，历史里的旧口令就是一个无害的字符串。
- **如果作者仍决定改写**：用 `git filter-repo` 一次性替换敏感字符串，强推后通知所有已知克隆方；这件事必须在口令轮换之后做，不能代替它。

### D3 清理完成前临时转为私有

- **选择**：建议先转私有，等任务组 2–4 完成后再公开。
- **理由**：清理需要时间，而暴露是实时的。GitHub 保留仓库的星标与关注者，转私有再转回来没有损失。
- **代价**：清理期间简历上的仓库链接对招聘方不可见。如果正在投递期，可以改为"先完成任务组 1（换口令），再尽快完成任务组 2.2（删掉最敏感的那几行）后立即推送"，把窗口压到一次提交之内。

### D4 OpenSpec 的整理方式：机械转换，不重写内容

- 主规格：补 `## Purpose`；把归档时原样并入的"增量"内容整理成正式规格（需求头改为 `### Requirement:`，场景改为 `#### Scenario:` 加 `WHEN` / `THEN`）。
- 在途变更：`## 新增需求` 改为 `## ADDED Requirements`，场景标签同步替换。可以用脚本批量做，再人工过一遍。
- `openspec/config.yaml`：规则键 `spec` 改为 `specs`。改完之后那条"每条需求至少 2 个场景、只描述行为"的规则才真正开始生效。
- 归档：任务全勾的 6 个直接归档；任务全空但已上线的 4 个，按实际功能补一条验收记录后归档；`reservation-history-panel` 的功能已在后续提交中移除，关闭并注明原因；`llm-assistant` 没有规格，补一份或标记为不涉及规格；`seat-status-live-push` 只有提案，注明依赖 `ws-session-integrity`。
- 注意：归档会把增量合入主规格，所以必须先把增量头改成标准格式再归档，否则合不进去。

### D5 规格校验放进 CI

- **选择**：CI 增加一步 `openspec validate --all --strict`。CLI 通过 `npx` 调用，不引入到项目依赖。
- **理由**：这次的失效是 CLI 升级造成的，没有任何东西提醒。放进 CI 之后，下次格式漂移会在推送时被发现。

### D6 未修复的安全问题不先于修复公开

- **选择**：`security-hygiene`、`integrity-root-fix`、`ws-session-integrity` 与评审文档留在本地，等各自的修复部署到线上之后再推送。README 在此之前可以先单独推送（把远端落后 17 个提交里只涉及文档与前端的部分拆出来）。
- **理由**：把"哪里有洞、怎么复现"写在公开仓库里，而洞还没补，等于替别人做了侦察。已有的归档提案里也有攻击复现的描述，那些对应的修复早已上线，可以保留。
- **操作上的难点**：本地的 17 个提交里混有文档与代码。做法是新建一个只含 README 与清理后文档的提交放在最前面推送，其余提交等修复上线后再推；不做变基。

## Risks / Trade-offs

- [归档时增量格式不对导致合入失败] → 先完成 D4 的格式转换，逐个校验通过后再归档。
- [清理时漏掉散落的线上地址] → 以 `git grep` 的结果为清单逐个处理，验收第 2 条用同一个命令复查。
- [转私有期间招聘方打不开] → 见 D3 的替代方案；或在简历上注明"清理中，可提供演示"。
- [改写历史导致协作者的克隆失效] → 默认不改写。

## Migration Plan

1. **今天**：任务组 1（换口令、排查访问记录）。
2. **随后**：任务组 2.2（删掉最敏感的内容）→ 单独提交并推送一个只含文档清理的提交。
3. **再之后**：文档拆分、README、OpenSpec 整理、CI 校验。
4. **最后**：等 `security-hygiene` 上线后，推送其余提交。

## Open Questions

- 私有交接文档的最终位置由作者决定，不影响本变更的其它任务。
