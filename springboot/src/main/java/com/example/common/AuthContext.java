package com.example.common;

import javax.servlet.http.HttpServletRequest;

/**
 * 读取当前请求的操作者身份。
 *
 * 拦截器验签后把 {@link AuthPrincipal} 放进请求属性，控制器从这里取——
 * 不再由控制器自己从请求里"猜"当前是谁，也不再出现 userId / userRole 两个含义会串的属性名。
 */
public final class AuthContext {

    /** 请求属性名 */
    public static final String ATTRIBUTE = "authPrincipal";

    private AuthContext() {
    }

    /** 当前操作者（用户或管理员）；没有身份时返回 null */
    public static AuthPrincipal current(HttpServletRequest request) {
        Object value = request == null ? null : request.getAttribute(ATTRIBUTE);
        return value instanceof AuthPrincipal ? (AuthPrincipal) value : null;
    }

    /** 当前操作者必须是一位读者；管理员或没有身份时返回 null */
    public static AuthPrincipal currentUser(HttpServletRequest request) {
        AuthPrincipal principal = current(request);
        return principal != null && principal.isUser() ? principal : null;
    }

    /** 当前操作者必须是一位管理员；读者或没有身份时返回 null */
    public static AuthPrincipal currentAdmin(HttpServletRequest request) {
        AuthPrincipal principal = current(request);
        return principal != null && principal.isAdmin() ? principal : null;
    }
}
