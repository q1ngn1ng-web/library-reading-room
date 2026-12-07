# Design

动机见 `proposal.md` 的 Why，行为约束见 `specs/frontend-client-integrity/spec.md`。本文是写给**没有读过本项目的前端实施者**的：先读"实施者须知"，再读 Decisions。

## Context

- 技术栈：Vue 2.6（Options API）+ Vue Router 3 + Vuex 3 + Element UI 2.15 + Axios，构建用 Vue CLI 5。路由是 history 模式。
- 部署形态：前端是静态文件，由 Nginx 托管；**只有 `/api/` 前缀的请求会被转到后端**（`.env.production` 里 `VUE_APP_BASE_API=/api`）。因此任何发往后端的请求都必须带 `/api` 前缀。
- 身份与令牌：用户与管理员是两套账号、两个令牌，分别存在 `localStorage` 的 `user-token` 与 `admin-token`。后端只认请求头 **`token`**（不是 `Authorization`）。后端返回 HTTP 401 表示登录失效。
- axios 实例（`src/utils/request.js`）已经自动做了三件事：拼基地址、按当前路径推断身份并附加 `token` 头、遇到 401 清凭证并跳登录页。

## 实施者须知

**先读这些，按顺序**

1. 本变更的 `proposal.md` 与 `tasks.md`。
2. `openspec/docs/design-review-2026-12-06.md` 的第 4 节"整改路线与变更对应"（发布顺序图）。
3. 后端三个变更的 `proposal.md` 中的"What Changes"：`security-hygiene`、`integrity-root-fix`、`ws-session-integrity`——它们定义了前端要适配的接口与协议。
4. 源码：`src/utils/request.js`、`src/utils/websocket.js`、`src/router/index.js`、`src/api/` 全部文件、`src/views/chat/ChatRoom.vue`。

**几个容易踩的坑**

- `el-upload` 的 `action` 是**浏览器直接发起的请求**，不经过 axios 实例。所以基地址、`token` 头、401 处理对它一概不生效，必须另外处理（见 D3）。
- `src/utils/request.js` 与 `src/utils/websocket.js` 都靠"当前路径是否以 `/admin` 开头"来决定用哪个令牌。改路由时必须同步这两处。
- 消息与用户对象里的 `displayName`、`nickname`、`username`、`name` 四个字段历史上混用，渲染处是层层回退的。改动渲染逻辑时四个都要照顾到。
- 后端的业务错误是 HTTP 200 加 `code: "-1"`，只有登录失效是 401、限流是 429。不要用 HTTP 状态判断业务成败。
- 不要在生产构建里留调试日志；不要把任何账号口令写进文档、截图或提交说明。

**当前线上现象（可直接复现，用来对照修复效果）**

- 管理员在"个人中心"点"更换头像"：Network 里 `POST /admin/avatar` 返回 405，界面没有任何提示。
- 用户在"个人信息"上传头像：接口返回的地址形如 `http://<主机>/files/<文件名>`，打开后是网页而不是图片。
- 聊天室里发一条匿名消息，刷新页面后它显示的是真实昵称（这一条由后端的 `integrity-root-fix` 修复，切片 C 负责让渲染不再依赖身份字段）。

## Goals / Non-Goals

**Goals**

- 每一处与后端的接线都经过端点级的实测，而不是"代码看起来对"。
- 四个切片可以分别发布，顺序约束写在明面上。

**Non-Goals**

- 不重构大组件（最大的单文件有 1029 行），不做状态管理改造。
- 不补前端自动化测试体系。

## 发布顺序与冲突避让

```text
切片 A ──► security-hygiene ──► 切片 B
                                  （B 早于 security-hygiene 发布 = 管理员一上传头像就被锁死）

integrity-root-fix ──► ws-session-integrity ──► 切片 C
（C 早于这两个发布 = 读不到 senderRole，管理员的消息会被当成无名用户）

切片 D：无依赖
```

**热区文件（后端变更不会碰前端，但其它前端会话可能在改）**

| 文件 | 本变更会改什么 |
| --- | --- |
| `src/utils/request.js` | 只删 `X-Role` 一行；其余逻辑不动 |
| `src/utils/websocket.js` | 发送时带消息标识、重连退避 |
| `src/views/chat/ChatRoom.vue` | "我的消息"判定、发送者类型渲染、错误回执处理 |
| `src/views/admin/ProfileManagement.vue`、`src/views/user/Profile.vue` | 上传方式 |

**禁止触碰**

- `vue/.env.production`：`VUE_APP_BASE_API=/api` 是线上同源部署的前提。
- `vue/dist/`：构建产物，已被忽略，不要手工改。
- 设计变量与主题：10-27 的视觉升级成果。
- 任何 `springboot/` 下的文件。

**提交约定**：conventional commits，前缀 `feat(frontend)` / `fix(frontend)` / `chore(frontend)`；每个切片单独成笔，便于按依赖顺序发布。发布方式是在服务器上 `npm run build`，构建产物由 Nginx 直接托管。

## Decisions

### D1 头像地址的解析放在前端，后端只给相对路径

- **选择**：`security-hygiene` 之后，上传接口返回 `/files/<文件名>`，默认头像也是这个形式。前端新增 `resolveAvatar(src)`：
  - 以 `http://` 或 `https://` 开头 → 取路径最后一段文件名，按下一步处理；
  - 以 `/files/` 开头 → 返回"接口基地址 + 该路径"；
  - 其它裸文件名（历史演示数据里的 `avatar1.png` 这类）→ 先确认服务器上传目录与前端打包资源里各有哪些文件，再定规则；
  - 空值或解析不出 → 默认头像（`src/assets/default-avatar.png`）。
- **理由**：接口的基地址（线上是 `/api`，本地是 `http://localhost:9090`）只有前端知道。后端过去自己拼主机和端口，结果在线上拼出了一个落在静态站点上的地址。
- **备选**：后端继续返回完整地址，通过反代头推断对外的主机名与协议。否决：要让后端正确处理转发头，部署细节仍然进入了业务代码。

### D2 "我发的消息"用客户端生成的消息标识判断

- **选择**：发送时生成一个随机 `clientId` 随消息发出，服务端会在广播时原样回显（由 `ws-session-integrity` 提供）。前端发送后先把消息以"发送中"的形态插入列表，收到回显同一 `clientId` 的广播后替换它；"是否靠右"只看这个标识。
- **理由**：现有的判断是 `message.userId === 当前用户 id`。后端整改之后，管理员与助手的消息 `userId` 为空，匿名消息的广播体也不带身份——这个判断在两种情况下都会失效。
- **备选**：让服务端在广播里额外带一个"是否发送者本人"的标记。否决：同一条广播是发给房间里所有人的，做不到因人而异，除非拆成单播。
- **兼容**：旧后端不回显 `clientId`。切片 C 必须在后端上线之后才发布，所以不需要兼容层。

### D3 上传改走 axios 实例

- **选择**：`el-upload` 不再用 `action`，改用自定义的 `http-request`，内部用 axios 实例以表单方式上传。两个上传入口（用户头像、管理员头像）共用一个上传工具函数。
- **理由**：这样基地址、`token` 头、401 自动登出、统一的错误提示全部自动获得，不需要为 `el-upload` 另写一套头配置和错误处理。
- **备选**：保留 `action`，手工配置 `headers` 并处理 `on-error`。否决：每个上传入口都要重复一遍，漏配头名就是现在这个 405 / 401 的结果。

### D4 重连退避

- **选择**：间隔依次为 1、2、4、8、16 秒，各加 0 到 1 秒的随机抖动，最多 5 次；用尽后提示"请刷新页面重试"。
- **理由**：现在是固定 3 秒 × 5 次。服务重启时所有客户端会在同一时刻以同一节奏重连。抖动与退避是这类问题的标准做法，改动只在 `websocket.js` 的一个方法里。

### D5 ESLint 的落地方式

- **选择**：使用 Vue CLI 的 ESLint 插件，规则集采用适用于 Vue 2 的推荐集。先保证**错误级**为 0 并纳入 CI；警告级允许存量，逐步清。
- **备选**：一次性把警告也清零。否决：76 处调试输出加上大量未使用变量，一次改完的 diff 会淹没真正的接线改动。
- **清理原则**：注释掉的调试代码直接删；`console.log` 删；有诊断价值的 `console.warn` / `console.error` 保留；通过构建配置在生产环境剔除调试输出作为第二道保险。

### D6 定时器盘点

- **范围**：首页的刷新定时器、座位状态检查器、WebSocket 心跳。逐个确认：组件销毁时清理；登出时清理；后端返回登录失效时清理。
- **理由**：验收标准是"登出后 Network 面板不再有轮询请求"。

## Risks / Trade-offs

- [切片 B 早于后端发布] → 任务 3.1 的验证步骤包含"用原密码仍能登录"；提交说明里写明依赖。
- [切片 C 的后端协议尚未上线就开工] → 可以先写代码但不得发布；发布前在 staging 或本地后端上确认广播里有 `senderRole` 与 `clientId`。
- [`resolveAvatar` 对裸文件名的规则定错] → 规则取决于服务器上传目录的真实内容，任务 1.2 要求先核实再写。
- [引入 ESLint 带来大量无关改动] → lint 相关的格式化改动与功能改动分开提交。

## Migration Plan

切片 D 可以随时发布。切片 A 先于 `security-hygiene`，切片 B 后于它，切片 C 最后。每个切片发布后按 proposal 的验收清单手测并留痕。回滚方式：重新构建上一个版本的前端。

## Open Questions

- 管理端"违规消息删除"是否补做（待拍板）。不做的话，README 里要删掉这一项功能表述。
