# Tasks: email-notify

- [x] 1.1 迁移：user 加 email 列（幂等 SQL）+ 实体字段（0.5h）
      验证：重复执行不报错
- [x] 1.2 绑定接口 PUT /user/email（校验+更新+失效缓存）（0.5h）
      验证：curl 合法/非法两例
- [x] 1.3 MailService（spring-boot-starter-mail + 环境变量，未配置降级）+ pom 依赖（1h）
      验证：无 SMTP 时发送跳过且主流程正常（单测 mock）
- [x] 1.4 触发点：举报处理后通知举报人（匿名不发）（0.5h）
      验证：单测覆盖发送/跳过两分支
- [ ] 1.5 真实发信验收（**需用户提供 SMTP 授权码**）+ 归档（0.5h，阻塞于凭据）
