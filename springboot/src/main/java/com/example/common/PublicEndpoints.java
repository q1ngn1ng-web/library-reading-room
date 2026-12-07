package com.example.common;

/**
 * 不需要登录就能访问的入口清单——鉴权拦截器的唯一依据。
 * 没登记在这里的接口一律要求令牌：以后新增接口默认是受保护的，不会因为"忘了配"而裸奔。
 * WebSocket 握手（/imserver/**）由容器直接升级连接，不经过拦截器，所以不在此列。
 */
public final class PublicEndpoints {

    private PublicEndpoints() {
    }

    public static boolean isPublic(String method, String path) {
        if (method == null || path == null) {
            return false;
        }
        // 跨域预检由浏览器发出，不会携带自定义请求头
        if ("OPTIONS".equals(method)) {
            return true;
        }
        if ("HEAD".equals(method)) {
            method = "GET";
        }
        if ("/captcha".equals(path) || "/error".equals(path)) {
            return true;
        }
        boolean get = "GET".equals(method);
        boolean post = "POST".equals(method);
        // 头像直链：<img> 发出的请求带不了令牌头
        if (get && path.startsWith("/files/")) {
            return true;
        }
        if (post && ("/user/login".equals(path) || "/user/register".equals(path)
                || "/admin/login".equals(path))) {
            return true;
        }
        // 临时放行：线上前端的头像上传请求还没带令牌头，等前端切片 A 发布后删除这一行（任务 3.4）
        return post && "/files/upload".equals(path);
    }
}
