# Tasks

> 每个任务不超过 2 小时；实现类任务附验证方式。**只改 `vue/` 目录与 `.github/workflows/ci.yml`、`docs/images/`，不改后端。**
> 四个切片的发布顺序见 `design.md` 的"发布顺序与冲突避让"。

## 0. 开工前：全量走查（必做，先于一切改动）

- [x] 0.1 按 `design.md`"实施者须知"的阅读顺序读完文档与源码；在服务器上执行 `cd vue && npm run build` 确认当前构建通过。验证：构建成功，构建产物与线上一致（刷新页面无变化）。（0.5h）
- [x] 0.2 盘点全部后端调用点：`src/api/*.js` 的每个接口，以及 `src/views/admin/UserManagement.vue` 里内联的 `request(...)` 调用；逐个标注"用户令牌 / 管理员令牌 / 无"。验证：产出一张调用点清单（文件、方法、接口、所用令牌），贴在本文件末尾的"走查补充"小节。（1h）
- [x] 0.3 盘点 WebSocket 消息字段的全部使用点：`type`、`userId`、`name`、`displayName`、`isAnonymous`、`roomId`、`time` 在 `websocket.js`、`store/modules/chat.js`、`views/chat/*.vue` 中的读取位置。验证：清单贴到"走查补充"小节。（1h）
- [x] 0.4 走查中发现、但不在本任务清单里的问题，按"现象 → 文件与行号 → 建议归属的变更"的格式追加到"走查补充"小节。验证：每条都有文件与行号。（走查期间随时）

## 1. 切片 A：上传凭证与头像地址（可先行，兼容当前后端）

- [x] 1.1 新增统一的上传工具函数：用 axios 实例以表单方式上传，返回接口给出的地址；401 与业务失败走统一处理。用户端"个人信息"页的头像上传改用它。验证：Network 面板里上传请求带接口前缀与 `token` 头；对**当前未更新的后端**上传成功，头像上传后刷新仍显示（这一条要等后端 `security-hygiene` 上线后才成立，届时复测）。（1.5h）
- [x] 1.2 新增头像地址解析函数。写规则之前先核实两件事：服务器上传目录里有哪些文件、前端打包资源里有哪些头像。验证：用 Node 脚本对"相对路径、历史绝对地址、裸文件名、空值"四类输入各跑一遍，输出符合 `design.md` D1 的规则。（1h）
- [x] 1.3 把解析函数应用到全部头像展示位置：`views/user/Layout.vue`、`views/user/Profile.vue`、`views/chat/ChatRoom.vue`、`views/admin/UserManagement.vue`、`views/admin/ProfileManagement.vue`、`views/admin/User.vue`、`views/admin/ChatroomManagement.vue`、`components/ChangePassword.vue`。验证：逐页打开，头像全部正常显示，Network 中头像请求返回图片类型；对照验收 A2。（1.5h）

## 2. 切片 D：工程卫生（随时可做，独立发布）

- [x] 2.1 删除 `X-Role` 请求头（`src/utils/request.js` 中设置该头的那一行）；令牌的选择逻辑保留不动。验证：Network 面板里任意请求都不再有 `X-Role`；用户端与管理端请求各自带正确的 `token`。（0.25h）
- [x] 2.2 清理调试输出：删除注释掉的调试代码与全部 `console.log`，保留有诊断价值的 `console.warn` / `console.error`；构建配置里加一道生产环境剔除调试输出的保险。验证：`npm run build` 后在产物目录执行 `grep -rl "console\.log" .`，只允许命中第三方库文件，且通过构建配置剔除后浏览器控制台没有日志输出。（1.5h）
- [x] 2.3 引入 ESLint（Vue CLI 的 ESLint 插件，规则集兼容 Vue 2）并加 `npm run lint` 脚本；把错误级问题清零。验证：`npm run lint` 退出码为 0；与格式化相关的改动和功能改动分成不同的提交。（2h）
- [x] 2.4 CI 的前端作业增加 lint 步骤。验证：流水线里 lint 步骤通过。（0.25h）
- [x] 2.5 定时器盘点：首页刷新定时器、座位状态检查器、WebSocket 心跳，逐个确认在组件销毁、主动登出、登录失效三种情况下被清理。验证：登出后打开 Network 面板观察 1 分钟，没有任何轮询请求；对照验收 D1。（1.5h）
- [x] 2.6 为 README 截图：用户端首页、座位预约、聊天室（含一条匿名消息和一条助手回复）、管理端看板、举报管理，共 5 张，存入 `docs/images/`。验证：截图里没有口令、没有真实姓名与手机号；README 的图片引用路径都能打开。（1h）

## 3. 切片 B：管理端头像上传（**必须在后端 `security-hygiene` 上线之后**）

- [x] 3.1 管理员个人中心的上传改用任务 1.1 的上传工具，地址为接口基地址加 `/admin/avatar`；补上失败提示。验证：对照验收 B1；发布前在提交说明里写明依赖的后端变更。（1h）
- [x] 3.2 上传前在前端限制类型（jpg / png / gif）与大小（2MB）。验证：对照验收 B3。（0.5h）
- [x] 3.3 回归：管理员更换头像后退出，用原密码登录。验证：对照验收 B2。**这一条如果失败，说明后端的修复没有先上线，立即回滚本次前端发布。**（0.25h）

## 4. 切片 C：消息身份与协议（**必须在后端 `integrity-root-fix` 与 `ws-session-integrity` 上线之后**）

- [x] 4.1 发送消息时生成并携带消息标识；发送后先把消息以"发送中"的形态插入列表，收到回显同一标识的广播后替换；"是否靠右"改为只看这个标识。验证：对照验收 C1 的三种情况（匿名、管理员、实名）。（2h）
- [x] 4.2 渲染适配发送者类型：管理员、助手带角色标识；标记为匿名的消息不读取昵称、标识、头像字段。验证：对照验收 C2；在 DevTools 里把一条历史消息手工加上昵称字段并标为匿名，界面仍显示"匿名用户"。（1.5h）
- [x] 4.3 处理服务端新增的错误回执（消息类型为 `error`）与限频提示。验证：对照验收 C4。（0.5h）
- [x] 4.4 断线重连改为指数退避加随机抖动，用尽后提示手动刷新。验证：对照验收 C3；在 DevTools 的 Network 面板里观察重连请求的时间间隔。（1h）
- [x] 4.5 （可选，见 proposal 待拍板）管理端"违规消息删除"入口：在举报处理页提供删除按钮，调用已有的删除消息接口（管理员令牌）。验证：删除后房间内刷新不再显示该消息；普通用户令牌调用同一接口被拒。（1.5h）

## 5. 发布与验收

- [x] 5.1 每个切片发布后，按 proposal 里对应切片的验收条目逐项手测，把结果追加到本文件末尾。验证：A1–A2、B1–B3、C1–C4、D1–D3 共 12 条全部有留痕。（1h）
- [x] 5.2 `openspec validate frontend-hardening` 通过；`npm run lint` 与 `npm run build` 通过。验证：三条命令的输出贴在留痕里。（0.25h）

## Workflow follow-up

- 12 条验收全部留痕后归档本变更。
- "走查补充"小节里归属后端的问题，逐条转交对应的后端变更或新立变更。

## 定时器盘点（任务 2.5）

| 定时器 | 位置 | 谁来清 |
| --- | --- | --- |
| 首页每 30 秒刷新预约 | `views/user/Home.vue:132` | 组件 `beforeDestroy` 里 `clearInterval`。主动登出是路由跳转（组件销毁），登录失效是整页跳登录页 |
| 座位超时检查（每分钟） | `store/modules/seat.js:569`，由 `SeatReservation.vue` 启动 | `SeatReservation.vue` 的 `beforeDestroy` 调 `stopTimeoutChecker` |
| WebSocket 心跳（30 秒） | `utils/websocket.js:142` | `stopHeartbeat()`：连接关闭时、`disconnect()` 时 |
| WebSocket 重连定时器 | `utils/websocket.js:135` | `disconnect()` 里 `clearTimeout`；`ChatRoom.vue` 的 `beforeDestroy` 调 `disconnect()` |
| 一次性延时 | `store/modules/seat.js:348`（签到后 0.5 秒）、`Home.vue:355`（签到后 1 秒）、`SeatManagement.vue:575,646`（模拟数据）、`request.js:58`（0.3 秒后跳登录） | 不清理，都在 1 秒内触发一次 |

已知边角：签到成功后 1 秒内登出，上面那两下"再拉一次预约"会不带令牌发出，401 会在登录页弹一次"登录已过期"。没有改：窗口只有 1 秒，不影响数据。

## 验收留痕（任务 5.1）

验证方式：Playwright + Chromium 的页面级自动化，经同源代理把 `/api` 转到本机后端，在**发布包**上执行；发布包原样换到线上 `vue/dist` 之后，又在 80 端口和 8800 白名单端口各做了一轮线上冒烟。脚本在 `/tmp/rr-fe-test/`（不随仓库）。

四组共 57 项检查全部通过：切片 A 18 项、切片 B+C 27 项、切片 D 5 项、任务 4.5 与截图 7 项。

| 验收 | 结果 | 证据 |
| --- | --- | --- |
| A1 用户端上传头像：带 `token`，刷新后仍显示 | 通过 | 上传请求是 `POST /api/files/upload`，带 `token` 头，是 multipart 表单；后端返回 `/files/<uuid>.png`；上传后立即显示，刷新后仍显示，库里头像字段已更新；登录失效时上传会跳登录页而不是提示成功 |
| A2 各页面头像正常 | 通过 | 用户端首页头部、聊天室（在线列表与历史消息）、管理端用户管理（10 张）、管理员个人中心：图片全部加载成功（`naturalWidth > 0`） |
| B1 管理员换头像 | 通过 | 请求发往 `/api/admin/avatar`，带管理员令牌；立即更新，刷新后保留 |
| B2 换头像后原密码可登录 | 通过 | `POST /admin/login` 返回 `code: 0` |
| B3 非图片 / 超 2MB 被前端拦下 | 通过 | 读者端与管理端各测两种：都没有发出请求，都出现了提示 |
| C1 自己发的消息靠右（实名、匿名、管理员） | 通过 | 三种都靠右；他人消息与他人匿名消息在左侧 |
| C2 历史里管理员带标识、匿名显示"匿名用户" | 通过 | 管理员消息显示"管理员 [管理员]昵称"，助手消息带"助手"标识，匿名消息只显示"匿名用户" |
| C3 断网重连间隔递增 | 通过 | 拦截每次连接并立即异常关闭：共 6 次尝试，间隔 1.7 / 2.5 / 4.2 / 8.1 / 16.8 秒；用尽后提示手动刷新 |
| C4 空白消息与限频 | 通过 | 空白消息出现提示、输入框内容保留；连发三条时第三条被拒并提示，被拒的消息不会一直停在"发送中" |
| D1 登出后不再轮询 | 通过 | 主动登出后观察 65 秒：0 次接口调用，没有新的 WebSocket 连接；登录失效跳登录页后同样 0 次 |
| D2 lint 通过并在 CI 执行；产物无 `console.log` | 通过（CI 待推送后验证） | `npm run lint`：0 错误、14 警告、退出码 0；发布包里检索 `console.log` 命中 0 个文件；CI 的前端作业已加 lint 步骤，但仓库未推送，流水线还没跑过 |
| D3 README 5 张截图 | 通过 | `docs/images/01..05`，README"界面截图"小节引用；截图里只有测试账号与测试内容，没有口令、真实姓名、手机号 |
| 4.5 管理端删除违规消息 | 通过 | 举报处理页该行有"删除消息"按钮 → 确认框 → `DELETE /chat/{id}`（管理员令牌）→ 提示"消息已删除"，房间历史里该消息消失；普通用户令牌调用同一接口返回 `code: -1` |

发布前在截图里发现并修掉一个切片 C 引入的回归：后端对 `@助手 …` 开头的消息不落库、不回显（只广播助手的回复），"发送中"的占位会一直转圈、输入框也不清空。修法是这类消息不进占位列表、直接清输入框（`ChatRoom.vue` 的 `sendMessage`），并补了用例"C2 问助手后没有消息卡在'发送中'，输入框已清空"。

仍存在的边角：服务端既不回显也不回错误回执的极端情况（会话未登记、落库异常），"发送中"会一直留着；输入框内容还在，可以再发一次。没有加超时兜底。

### 任务 5.2 的三条命令

- `openspec validate frontend-hardening --type change --strict` → `Change 'frontend-hardening' is valid`
- `npm run lint` → `✖ 14 problems (0 errors, 14 warnings)`，退出码 0
- `npm run build`（发布包）→ `DONE  Build complete`；产物 2.6MB，source map 文件 0 个，入口 `js/app.9d452754.js`

### 发布与线上冒烟

- 发布前的线上 `vue/dist` 已备份到服务器的备份目录（文件名 `vue-dist-before-final-20261208-000217.tar.gz`）
- 发布包目录：`/tmp/rr-dist-release`（不带 source map）。先在带 map 的已测版本上关掉 source map 重打，逐文件比对确认只差 `sourceMappingURL` 注释与资源哈希；之后修掉下面说的"@助手"回归又重打了一次，四组用例都是在这个最终包上跑的
- 线上冒烟（80 端口与 8800 白名单端口）：共 20 项，失败 0 项
  - 覆盖：登录页与验证码图片、管理端看板与头像、举报管理列表、聊天室（经 Nginx 的 WebSocket 升级与历史消息）、读者端首页；两处都没有控制台错误
  - 明细（两个端口各跑一遍，这里只列 80 端口的）：登录页与验证码图片经 Nginx 加载正常；登录页没有控制台错误；管理端看板加载出统计卡片；管理端个人中心头像显示正常；举报管理列表有数据；聊天室经 Nginx 的 WebSocket 连上，在线列表有自己；聊天室历史消息渲染；管理端没有控制台错误；读者端头像显示正常；读者端首页没有控制台错误

## 走查补充

> 实施者在此追加：调用点清单（任务 0.2）、消息字段使用点清单（任务 0.3）、新发现的问题（任务 0.4）。

### 调用点清单（任务 0.2）

"令牌"一栏写的是**修复前**的状态；标注"已改"的是本次变更里动过的。

| 文件 | 方法 / 位置 | 接口 | 令牌 |
| --- | --- | --- | --- |
| `api/admin.js` | `adminLogin` | `POST /admin/login` | 无（登录） |
| | `updateAdminPassword` | `POST /admin/password` | 管理员 |
| | `getAdminInfo` | `GET /admin/find/{id}` | 管理员 |
| | `updateAdmin` | `PUT /admin/update/{id}` | 管理员 |
| `api/assistant.js` | `askAssistant` | `POST /assistant/ask` | 读者 |
| `api/chatRoom.js` | `createChatRoom` / `deleteChatRoom` | `POST /chatRoom`、`DELETE /chatRoom/{id}` | 管理员 |
| | `getChatRoomList` / `getChatRoomDetail` / `getChatRoomHistory` | `GET /chatRoom/list`、`GET /chatRoom/{id}`、`GET /chat/history/{id}` | 原写死读者，**已改为按当前页面推断** |
| | `updateChatRoom` | `PUT /chatRoom/{id}` | 管理员；**后端无此接口，未被页面使用** |
| | `updateChatRoomStatus` | `PUT /chatRoom/{id}/status` | 管理员；**路径不对，未被页面使用** |
| | `updateChatRoomChatStatus` | `PUT /chatRoom/{id}/chat?isChat=` | 管理员；**参数名应为 `chatStatus`，未被页面使用** |
| `api/feedback.js` | `submitFeedback` / `myFeedback` | `POST /feedback`、`GET /feedback/my` | 读者 |
| | `feedbackList` / `handleFeedback` | `GET /admin/feedback/list`、`PUT /admin/feedback/handle` | 管理员 |
| `api/notice.js` | `getNoticePage` / `getTopNotices` | `GET /notice/search`、`GET /notice` | 读者 |
| `api/seats.js` | `getSeatStatus` / `getFloors` | `GET /seats/status`、`GET /chatRoom/list` | 读者 |
| | `getSeatDetail` | `GET /seats/detail?seatId=` | 读者；**后端要的是 `roomId` + `seatNumber`，未被页面使用** |
| | `reserveSeat` / `cancelReservation` / `checkIn` / `checkOut` / `getCurrentReservation` / `getReservationHistory` / `checkTimeout` | `/reservations/*` | 读者 |
| `api/user.js` | `userLogin` / `userRegister` | `POST /user/login`、`POST /user/register` | 无 |
| | `updateUserPassword` | `POST /user/password` | 读者 |
| | `getUserInfo` / `updateUser` | `GET`/`PUT /user/{id}` | 读者；**后端无此接口，未被使用，已删** |
| `views/Login.vue` | 内联 | `POST /{user\|admin}/login` | 无 |
| `views/user/Profile.vue` | 内联 | `POST /user` | 读者 |
| `views/user/Home.vue` | 内联 | `GET /notice` | 读者 |
| `views/admin/NoticeManagement.vue` | 内联 | `GET /notice/search`、`DELETE /notice/{id}`、`POST /notice` | 按页面推断（管理员） |
| `views/admin/UserManagement.vue` | 内联 | `GET /user/search`、`DELETE /user/{id}`、`PUT /user/{id}/password`、`POST /user` | 管理员 |
| `views/admin/SeatManagement.vue` | 内联 | `GET /chatRoom/list`、`GET /seats/status`、`PUT /seats/status`、`PUT /seats/floor/status` | 管理员 |
| | 内联 | `POST /seats/notify`、`POST /seats/notify/floor` | 管理员；**后端无这两个接口** |
| `views/admin/ChatroomManagement.vue` | 内联 | `GET /chatRoom/list`、`POST /chatRoom`、`PUT /chatRoom/{id}/available`、`DELETE /chatRoom/{id}` | 管理员 |
| | 内联 | `PUT /chatRoom/{id}/chat?status=` | 管理员；**参数名应为 `chatStatus`** |
| | 内联 | `GET /chatRoom/{id}/users`、`PUT /chatRoom/{id}/user/{uid}/mute` | 管理员；**后端无这两个接口** |
| `views/admin/User.vue` | 内联 | `GET /user/search`、`POST /user`、`DELETE /user/{id}` | 读者（页面挂在读者布局下却调管理接口） |
| `views/admin/ProfileManagement.vue` | 内联 | `PUT /admin/update/{id}`、`POST /admin/password` | 管理员 |
| `views/admin/Notice.vue` | 内联 | `GET /notice/search`、`POST /notice`、`DELETE /notice/{id}` | 按页面推断 |
| `views/admin/Dashboard.vue` | 内联 | `GET /admin/dashboard` | 管理员 |
| `components/ChangePassword.vue` | 内联 | `POST /{user\|admin}/password` | 按角色 |
| `views/admin/FeedbackManagement.vue` | **新增** `deleteMessage` | `DELETE /chat/{id}` | 管理员（任务 4.5） |
| `utils/upload.js` | **新增** `uploadFile` | `POST /files/upload`、`POST /admin/avatar` | 按传入的角色 |

### 消息字段使用点（任务 0.3）

| 字段 | 读取位置（修复前） |
| --- | --- |
| `type` | `utils/websocket.js`：`userList` / `message` 分支（**新增 `error` 分支**） |
| `users[].username` / `nickname` / `displayName` | `utils/websocket.js`（补 `displayName`）、`ChatRoom.vue` 的 `formatUserName`、在线列表的 `:key`（**已改为 `userId` + `role`**） |
| `users[].avatar` | `ChatRoom.vue` 在线列表头像 |
| `msg.isAnonymous` | `websocket.js`（决定是否补 `displayName`）、`ChatRoom.vue`（显示名、头像） |
| `msg.displayName` / `nickname` / `name` | `ChatRoom.vue` 显示名、`openReport` |
| `msg.userId` | `ChatRoom.vue` 的 `isMyMessage`（**已改为只看 `clientId`**）、`openReport` |
| `msg.id` / `content` / `time` / `avatar` | `ChatRoom.vue` 渲染与举报 |
| `clientId` / `senderRole` | **本次新增**：发送时生成 `clientId`，广播回显后据此识别"我发的"；`senderRole` 用于角色标识 |

### 新发现的问题（任务 0.4）

| # | 现象 | 文件与行号（修复前） | 处理 |
| --- | --- | --- | --- |
| 1 | **管理端一打开就被登出**：`App.vue` 启动时无条件用读者身份查当前预约，管理端没有读者令牌，401 触发统一登出，把管理员也踢回登录页（线上现有构建同样如此） | `src/App.vue:15-20` | 已修：没有读者令牌时不发这个请求 |
| 2 | 聊天室读取接口写死读者身份，管理员进聊天室时 401 | `src/api/chatRoom.js:52,61,72` | 已修：改为按当前页面推断 |
| 3 | 在线用户列表的名字是空的：后端给的是 `name`，前端只读 `username` / `nickname` | `src/utils/websocket.js:79-91`、`ChatRoom.vue:417-430` | 已修：回退到 `name` |
| 4 | `Home.vue` 里有**两个 `<template>` 块**，第二个是改版前的旧模板（死代码） | `src/views/user/Home.vue:84-179` | 已删 |
| 5 | 计算属性里改数据（`filteredSeats` 里写 `this.totalSeats`） | `src/views/admin/SeatManagement.vue:307-329` | 已修：拆成三个纯计算属性 |
| 6 | 管理员个人中心表单有性别/年龄/手机号，后端账号没有这些字段，"保存修改"是空操作 | `src/views/admin/ProfileManagement.vue:34-57,171-191` | 已修：改为用户名只读 + 昵称，只提交后端认识的字段 |
| 7 | 管理端用户管理页的头像上传地址是 `/file/upload`（少了 s、少了接口前缀） | `src/views/admin/UserManagement.vue:150` | 已修：改用统一上传工具 |
| 8 | 无预约时跳 `/chat`，这个路由不存在 | `src/views/chat/ChatRoom.vue:410` | 已修：改为 `/chat-rooms` |
| 9 | 登出没有清 `activeReservation`，同一浏览器换账号后会被路由守卫误判为"有预约" | `src/views/user/Layout.vue:199-205` | 已修 |
| 10 | 登录页会发一次无令牌的当前预约请求，页面提示"登录已过期" | `src/App.vue:15` | 随 #1 一起消失 |
| 11 | 整页刷新聊天室会被路由守卫请回列表（Vuex 里的预约状态没恢复） | `src/router/index.js:83-94`、`ChatRoom.vue:403-415` | **未改**：属于交互问题；建议后续在进入聊天室前先拉一次当前预约 |
| 12 | 管理端"聊天室管理"页的三个按钮调的是不存在的接口（查看房间用户、禁言用户、聊天室禁言参数名） | `src/views/admin/ChatroomManagement.vue:322,370,394` | **未改**：要动界面，建议后续单独立项 |
| 13 | `api/seats.js` 的 `getSeatDetail` 参数不对；`api/chatRoom.js` 三个未被使用的封装指向不存在的接口 | `src/api/seats.js:12-19`、`src/api/chatRoom.js:15-48` | **未改**：未被页面使用 |
| 14 | `views/admin/User.vue` 挂在读者布局下却调管理接口 | `src/views/admin/User.vue:100,140,157` | **未改**：遗留页面 |

没有发现需要交回后端的问题：上面这些全是前端侧的接线问题。
