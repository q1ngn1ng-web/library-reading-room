# 阅览室管理系统

基于 **Spring Boot + Vue** 前后端分离的图书馆阅览室管理系统：**座位预约 + 楼层聊天室**。

核心特色是「**物理身份 - 虚拟权限**」联动机制：将座位预约状态与聊天室访问权限动态绑定——读者只有持有有效预约（或已签到占用）的座位，才能进入对应楼层的聊天室发言；预约过期或退座后，连接会被服务端主动断开。以此实现图书馆物理空间资源与线上交流行为的双重约束。

## 功能特性

**用户端**
- 注册 / 登录（JWT + 验证码），个人资料与头像管理
- 多楼层座位分布查看、座位预约、签到、退座
- 预约超时自动释放（30 分钟未签到视为超时）
- 楼层聊天室：多房间消息隔离、匿名发言、心跳保活、断线重连
- 公告查看、个人预约历史

**管理端**
- 数据看板（在线用户数、活跃聊天室、预约统计）
- 用户管理（增删查、重置密码）、座位管理（单个/整层禁用）
- 聊天室管理（开放/关闭、禁言、违规消息删除）
- 公告发布与管理

## 界面截图

| 用户端首页 | 座位预约 |
| --- | --- |
| ![用户端首页](docs/images/01-user-home.png) | ![座位预约](docs/images/02-seat-reservation.png) |

| 楼层聊天室（实名、匿名与助手回复） | 管理端看板 | 举报管理 |
| --- | --- | --- |
| ![楼层聊天室](docs/images/03-chat-room.png) | ![管理端看板](docs/images/04-admin-dashboard.png) | ![举报管理](docs/images/05-feedback-management.png) |

## 技术栈

| 层 | 技术 |
| --- | --- |
| 后端 | Java 17、Spring Boot 2.7、MyBatis（XML + 通用 Mapper）、PageHelper |
| 实时通信 | 原生 WebSocket（`@ServerEndpoint` 多房间会话管理） |
| 认证 | JWT（java-jwt）+ 拦截器双角色校验、easy-captcha 验证码 |
| 其他 | Guava RateLimiter 接口限流、`@Scheduled` 定时任务、全局异常处理、Flyway 表结构迁移 |
| 前端 | Vue 2.6、Vue Router、Vuex、Element UI、Axios |
| 数据库 | MySQL 8.0 |
| 缓存 | Redis（验证码、登录失败锁定、改密后旧令牌失效、用户缓存） |

## 项目结构

```
├── springboot/               # 后端
│   └── src/main
│       ├── java/com/example
│       │   ├── controller/       # 接口层
│       │   ├── service/          # 业务层（含定时任务）
│       │   ├── dao/              # 数据访问层（MyBatis）
│       │   ├── entity/           # 实体与枚举
│       │   ├── common/           # JWT、WebSocket、限流、CORS 等基础组件
│       │   └── tools/            # 开发工具（演示数据写入）
│       └── resources
│           ├── db/migration/     # Flyway 表结构迁移（V1 起，应用启动时自动执行）
│           └── mapper/           # MyBatis XML
├── scripts/                  # 压测、数据归一化等脚本
└── vue/                      # 前端（Vue2 + Element UI）
    └── src
        ├── views/            # 用户端 / 管理端页面
        ├── store/            # Vuex（聊天、座位模块）
        └── utils/            # axios 封装、WebSocket 封装（心跳/重连）
```

## 快速开始

环境要求：JDK 17+、Maven 3.8+、Node 14+、MySQL 8.0+、Redis 6+

```bash
# 1. 建一个空库即可：表结构由后端启动时的 Flyway 迁移自动创建，不需要导入任何 SQL
mysql -uroot -p -e "CREATE DATABASE library_room DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci"

# 2. 写入演示数据（1 个管理员 + 2 个用户 + 楼层与座位；口令随机生成，只打印这一次）
cd springboot
DB_USERNAME=root DB_PASSWORD=你的密码 mvn -q spring-boot:run -Dapp.main-class=com.example.tools.SeedDemoData

# 3. 启动后端（敏感配置通过环境变量注入；JWT_SECRET 未配置会拒绝启动）
DB_USERNAME=root DB_PASSWORD=你的密码 JWT_SECRET=本地开发随意一串字符 mvn spring-boot:run

# 4. 启动前端
cd ../vue
npm install
npm run serve        # 默认 http://localhost:8080
```

| 环境变量 | 说明 | 默认值 |
| --- | --- | --- |
| `DB_HOST` / `DB_PORT` / `DB_NAME` | 数据库地址/端口/库名 | `localhost` / `3306` / `library_room` |
| `DB_USERNAME` / `DB_PASSWORD` | 数据库账号/密码 | `root` / 空 |
| `JWT_SECRET` | JWT 签名密钥（**必填，未配置拒绝启动**） | 无 |
| `REDIS_HOST` / `REDIS_PORT` / `REDIS_PASSWORD` | Redis：验证码、登录失败锁定、改密后旧令牌失效都依赖它 | `localhost` / `6379` / 空 |

**演示账号**：第 2 步会打印随机生成的口令（管理员 `admin`，用户 `20230001`、`20230002`）。仓库里不存放任何口令。

**表结构变更**：只改 `springboot/src/main/resources/db/migration/` 下的迁移文件（版本号递增），应用启动时自动执行；不要手工改库。

## 已知问题与 Roadmap

本项目正在持续重构加固，当前已知的技术债（也是接下来的迭代计划）：

- [x] **安全加固**（`security-hardening`）：密码 BCrypt 哈希存储（启动迁移器处理存量明文）；JWT 独立服务端密钥（未配置拒绝启动）；WS 握手 token 鉴权 + 服务端身份反查
- [x] **并发修复与 Redis 引入**（`reservation-integrity-redis`）：条件更新防超卖、预约终态保证（双扫描定时兜底）、验证码 TTL 一次性消费、用户缓存+写路径失效
- [x] **违规举报闭环**（`feedback-report`）：匿名举报 → Redis 限频防滥用 → WS 实时推送管理员 → 处理/驳回 → "我的举报"页回告
- [x] **测试与压测**（`test-ci-hardening`）：25 个单元测试 + GitHub Actions CI + 阶梯压测（1000 并发零超卖、542 req/s）
- [x] **业务功能扩展**（2026-10-31）：用户端侧边栏扩展（预约记录/公告中心/我的举报）、违规治理闭环、VL 摘要提速（导入 17.1→2.8 分钟，详见 shopkeeper 报告）
- [x] **AI 助手**（`llm-assistant` + `assistant-page` + `assistant-v3`）：侧边栏助手页 + 聊天室 @助手 双入口，查空座/靠窗/安静座/公告/代约/个性化推荐——LLM 只做意图解析，座位判断全走规则（安静座=同排邻座+对面±排宽均空闲，排宽为楼层参数；代约快捷句式正则直连）；推荐经代码验证循环（占位测试：连排被占自动避开）；已验收（百炼 deepseek-v4.1-flash-1017 免费额度）；无 key 自动下线
- [x] **邮箱通知一期**（`email-notify`）：用户绑定邮箱（`PUT /user/email`）+ 举报处理结果邮件通知；SMTP 未配置时静默降级
- [x] **用户端体验**（2026-10-31/11-02）：侧边栏扩展（预约记录/公告中心/我的举报/AI 助手）、token 失效自动登出（401）、座位图响应式修复、视觉升级
- [x] **生产部署与架构治理**：Nginx 同源反代（含 WS Upgrade）、后端仅内网监听、systemd 守护、密钥环境变量注入
- [ ] **RabbitMQ**：预约/签到/退座事件异步化，替代同步广播
- [ ] **部署工程化**：Dockerfile + docker-compose（MySQL/Redis/后端/Nginx）
- [ ] **占座举报限时释放**（`report-release`）：座位详情弹窗举报（不依赖预约）→ 15 分钟限时确认 → 超时自动释放（proposal 已在档，下一批候选）
- [ ] **闭馆时间预约限制**（暂缓：10 点后不可预约——用户 2026-11-02 决定线上测试期暂不启用，避免影响测试）
- [ ] **占座举报限时释放**（`report-release`）：proposal 已在档

## 历史说明

仓库内含 2025 年 2 月至 5 月的完整开发历史（`springboot/` 与 `vue/` 两条开发线合并而来）。
