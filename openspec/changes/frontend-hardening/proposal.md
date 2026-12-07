# Proposal

> 级别 P1 · 估时约 3 个工作日 · **本变更由前端实施者独立完成**，后端不在此范围内。
> 发现编号见 `openspec/docs/design-review-2026-12-06.md`。设计评审对前端只做了只读抽查，本变更的第一个任务就是补齐全量走查。

## Why

前端有三处线上可见的缺陷，并且后端的几个整改变更都需要前端"接线"才能生效或才不会出错：

- **管理端"更换头像"在线上是坏的**：请求发往 `/admin/avatar`（少了接口前缀），被 Nginx 以 405 拒绝；请求头名也不对（发的是 `Authorization`，后端读的是 `token`）。
- **头像地址是断链**：后端返回 `http://主机/files/文件名`，而线上只有 `/api/` 下的路径会转到后端，这个地址打开是首页的 HTML。
- **匿名消息刷新后显示真实昵称**：后端的映射问题（`integrity-root-fix` 修复），但前端"匿名只靠界面隐藏名字"的渲染方式也应该改为不依赖客户端隐藏。

此外，后端整改会带来三处协议与接口变化，前端必须按发布顺序适配，否则会把线上功能弄坏或触发后端已有的缺陷（例如前端一旦把头像上传修好，而后端的"哈希被二次编码"还没修，管理员上传头像后就会被锁死）。

工程层面：没有 ESLint，源码中有 76 处 `console.log` / `debugger`，仍在发送早已不被后端信任的 `X-Role` 请求头。

## What Changes

按可独立发布的四个切片组织：

- **切片 A（可先行，兼容当前后端）**
  - 用户端头像上传携带登录令牌。
  - 新增头像地址解析函数，统一处理相对路径、历史的绝对地址与裸文件名；应用到全部头像展示位置。
- **切片 B（必须在 `security-hygiene` 上线之后）**
  - 修复管理端头像上传：正确的接口地址、正确的请求头名、失败提示、上传前限制类型与大小。
- **切片 C（必须在 `integrity-root-fix` 与 `ws-session-integrity` 上线之后）**
  - 发送消息时携带客户端生成的消息标识，据此识别"我发的消息"，不再依赖 `userId`。
  - 渲染适配发送者类型；匿名消息不读取任何身份字段。
  - 断线重连改为指数退避加随机抖动。
  - 处理服务端新增的错误回执与限频提示。
  - 可选：为管理端补上"违规消息删除"的入口（后端接口已存在）。
- **切片 D（随时可做，独立发布）**
  - 移除 `X-Role` 请求头；清理注释掉的调试代码与 `console.log`。
  - 引入 ESLint 并纳入 CI。
  - 盘点页面定时器，确保登出与组件销毁后停止轮询。
  - 为 README 截取界面截图。

## 非目标

- 迁移到 Vue 3、TypeScript、Vite，或更换组件库。技术栈已停止维护是已知事实，当前不迁移。
- 界面改版。10-27 的视觉升级成果保持不动。
- 统一后端的响应结构（部分接口返回裸对象）——前端继续做兼容读取。
- 引入前端单元测试框架（纯函数用轻量脚本验证即可）。
- 修改任何后端代码。走查中发现的后端问题记录下来，交回对应的后端变更。

## Capabilities

### New Capabilities

- `frontend-client-integrity`：浏览器端在与后端的接线上必须满足的约束——上传凭证、头像显示、消息身份识别、发送者类型渲染、断线恢复、登出后的行为、代码卫生、界面展示。

### Modified Capabilities

无。

## Impact

**代码（均在 `vue/` 下）**

- `src/utils/request.js`、`src/utils/websocket.js`，新增 `src/utils/upload.js`、`src/utils/avatar.js`
- `src/views/admin/ProfileManagement.vue`、`src/views/user/Profile.vue`
- `src/views/chat/ChatRoom.vue`、`src/store/modules/chat.js`
- 其余出现头像的位置：`views/admin/UserManagement.vue`、`components/ChangePassword.vue`、`views/user/Layout.vue`、`views/admin/User.vue`、`views/admin/ChatroomManagement.vue`
- `package.json`（ESLint 相关开发依赖与 `lint` 脚本）、`.github/workflows/ci.yml`
- `docs/images/`（截图）

**与后端变更的发布顺序（硬约束，详见 design.md 的"发布顺序与冲突避让"）**

| 切片 | 相对后端的顺序 | 原因 |
| --- | --- | --- |
| A | 先于 `security-hygiene` | 该变更要求上传必须带令牌；切片 A 对旧后端无副作用 |
| B | 后于 `security-hygiene` | 后端"非改密入口不改哈希"的修复必须先上线 |
| C | 后于 `integrity-root-fix`、`ws-session-integrity` | 消息协议新增 `senderRole` 与 `clientId` 回显 |
| D | 无依赖 | — |

**验收清单（按切片）**

- A1 用户端上传头像：请求头里有 `token`，线上头像上传后刷新仍显示。
- A2 各页面（用户端布局、个人信息、聊天室、管理端用户管理、管理员个人中心）头像显示正常，Network 中头像请求返回图片类型。
- B1 管理员更换头像：请求发往带接口前缀的地址并成功，头像立即更新，刷新后保留。
- B2 该管理员随后用原密码可以登录。
- B3 选择非图片文件或超过 2MB 的图片时被前端拦下。
- C1 自己发的消息靠右，包括匿名消息；以管理员身份发言时同样靠右。
- C2 刷新后，历史中的管理员消息显示管理员标识，匿名消息显示"匿名用户"。
- C3 断开网络再恢复：连接自动恢复，重连间隔逐次增加。
- C4 发送空白消息：出现提示，输入框内容保留。
- D1 登出后，Network 面板不再出现页面轮询请求。
- D2 `npm run lint` 通过并已在 CI 中执行；生产构建产物中检索不到 `console.log`。
- D3 README 展示用户端与管理端共 5 张截图。

## 待拍板

| 事项 | 默认取值 | 备选 |
| --- | --- | --- |
| 是否补做管理端"违规消息删除"入口 | 做（可选任务 4.5） | 不做，同时在 README 中去掉该功能的表述 |
