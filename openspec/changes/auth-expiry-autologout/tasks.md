# Tasks: auth-expiry-autologout

- [x] 1.1 后端：`UnauthorizedException` + `JwtInterceptor` 三类认证失败改抛 + 全局处理器返回 HTTP 401（code:"401"）（0.5h）
      验证：单测——三类失败均 401；角色不足仍 200 业务错误
- [x] 1.2 前端：`utils/request.js` 统一过期处理（去重提示 + 清双角色凭证 + 整页跳 /login；登录页不重复处理）（0.5h）
      验证：手工将 token 改为无效串 → 一次提示 + 跳转 + 凭证清空
- [x] 1.3 回归：登录/预约/签到/聊天/举报全流程 + 限流 429 不变（0.5h）
      验收：proposal 验收 5 条逐项留痕
