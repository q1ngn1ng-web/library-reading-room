package com.example.common;

import cn.hutool.core.util.StrUtil;
import com.auth0.jwt.exceptions.JWTVerificationException;
import com.auth0.jwt.interfaces.DecodedJWT;
import com.example.exception.CustomException;
import com.example.exception.UnauthorizedException;
import org.springframework.web.method.HandlerMethod;
import java.lang.reflect.Method;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.resource.ResourceHttpRequestHandler;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

/**
 * JWT 拦截器：统一密钥本地验签（不查库），角色来自 token 声明，
 * 不再信任客户端 X-Role 头；/admin/** 路径强制要求 admin 角色。
 *
 * 范围是"默认全拦"：除了 PublicEndpoints 里登记的公开入口，任何接口没有令牌都进不来。
 * 新加的接口自动受保护，不会再出现"新增控制器忘了配拦截路径"的情况。
 */
@Component
public class JwtInterceptor implements HandlerInterceptor {

    private static final Logger log = LoggerFactory.getLogger(JwtInterceptor.class);

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        String path = requestPath(request);
        // 公开入口不要求令牌（清单见 PublicEndpoints）；静态资源不承载业务数据
        if (PublicEndpoints.isPublic(request.getMethod(), path)
                || handler instanceof ResourceHttpRequestHandler) {
            return true;
        }

        // 令牌只认请求头。URL 上带令牌会进访问日志、浏览器历史和 Referer，不再支持
        String token = request.getHeader("token");
        if (StrUtil.isBlank(token)) {
            throw new UnauthorizedException("无token，请重新登录");
        }

        Integer userId;
        String role;
        try {
            DecodedJWT jwt = JwtTokenUtils.verifyToken(token);
            userId = JwtTokenUtils.getTokenUserId(jwt);
            role = JwtTokenUtils.getTokenRole(jwt);
        } catch (JWTVerificationException e) {
            // 签名或有效期不对、以及签发后口令已被修改（令牌已吊销），对外都是 401
            throw new UnauthorizedException("token验证失败，请重新登录");
        } catch (Exception e) {
            log.error("token解析失败", e);
            throw new UnauthorizedException("token解析失败，请重新登录");
        }

        // 管理端路径必须持有 admin 角色 token，防止普通用户 token 调用管理接口
        if (isAdminPath(path) && !"admin".equals(role)) {
            log.warn("普通用户 token 访问管理接口被拒绝: uri={}, userId={}", path, userId);
            throw new CustomException("无权访问管理接口");
        }

        // @AdminOnly 注解接口：无论路径前缀如何，强制 admin 角色（access-control）
        if (handler instanceof HandlerMethod) {
            Method m = ((HandlerMethod) handler).getMethod();
            if (m.isAnnotationPresent(AdminOnly.class) && !"admin".equals(role)) {
                log.warn("非管理员访问 @AdminOnly 接口被拒绝: uri={}, userId={}", path, userId);
                throw new CustomException("无权访问管理接口");
            }
        }

        // 验签通过，把"身份类型 + 编号"放进请求上下文供 Controller 使用
        request.setAttribute(AuthContext.ATTRIBUTE, AuthPrincipal.of(role, userId));
        return true;
    }

    /** 管理端路径按前缀判断：/admin 或 /admin/... */
    static boolean isAdminPath(String path) {
        return "/admin".equals(path) || path.startsWith("/admin/");
    }

    /**
     * 用于判断的路径：取容器解码后的 servlet 路径，而不是原始 URI。
     * 原始 URI 里可以夹带路径参数（/admin;x=1/...）或百分号编码（/%61dmin/...），
     * 拿它做"按前缀判断"会被绕过；容器解码后的路径才是真正用于路由的那一个。
     */
    private static String requestPath(HttpServletRequest request) {
        String servletPath = request.getServletPath();
        if (StrUtil.isNotBlank(servletPath)) {
            return servletPath;
        }
        String uri = request.getRequestURI();
        String contextPath = request.getContextPath();
        return contextPath != null && !contextPath.isEmpty() && uri.startsWith(contextPath)
                ? uri.substring(contextPath.length()) : uri;
    }
}
