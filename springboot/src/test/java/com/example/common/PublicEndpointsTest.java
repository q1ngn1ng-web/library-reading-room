package com.example.common;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 公开入口清单：决定哪些请求不需要登录 */
class PublicEndpointsTest {

    @ParameterizedTest
    @CsvSource({
            "POST, /user/login",
            "POST, /user/register",
            "POST, /admin/login",
            "GET, /captcha",
            "GET, /error",
            "GET, /files/qy-default.png",
            "GET, /files/upload",      // 下载端点对任何名字都公开；找不到或不是图片一律 404
            "POST, /files/upload",      // 临时放行，待前端上传带上令牌后移除
            "OPTIONS, /user/findAll",
            "HEAD, /files/a.png",
            "POST, /error",             // 容器把出错的请求（含 POST）转发到 /error，必须放行
    })
    void publicEntries(String method, String path) {
        assertTrue(PublicEndpoints.isPublic(method, path), method + " " + path + " 应公开");
    }

    @ParameterizedTest
    @CsvSource({
            "GET, /user/login",          // 公开只认登记的方法
            "GET, /user/register",
            "PUT, /admin/login",
            "GET, /user",
            "GET, /user/search",
            "DELETE, /user/1",
            "PUT, /user/1/password",
            "POST, /user",
            "GET, /admin/dashboard",
            "POST, /reservations/reserve",
            "GET, /chat/history/1",
            "GET, /seats/status",
            "GET, /reservations/status/seats",
            "GET, /brand/new/endpoint",  // 未登记的新接口默认受保护
            "POST, /files",
            "PUT, /files/a.png",
    })
    void everythingElseRequiresToken(String method, String path) {
        assertFalse(PublicEndpoints.isPublic(method, path), method + " " + path + " 应要求登录");
    }
}
