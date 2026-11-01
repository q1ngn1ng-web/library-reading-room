package com.example.common;

import com.example.exception.CustomException;
import com.example.exception.UnauthorizedException;
import com.example.common.AdminOnly;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.lang.reflect.Field;

import static org.junit.jupiter.api.Assertions.*;

/** 认证失效语义单测：三类失败抛 UnauthorizedException（→HTTP 401）；角色不足仍是 200 业务错误 */
@ExtendWith(MockitoExtension.class)
class JwtInterceptorTest {

    private final JwtInterceptor interceptor = new JwtInterceptor();
    private final MockHttpServletResponse response = new MockHttpServletResponse();

    @BeforeAll
    static void initSecret() throws Exception {
        Field secret = JwtTokenUtils.class.getDeclaredField("SECRET");
        secret.setAccessible(true);
        secret.set(null, "unit-test-secret");
        Field hours = JwtTokenUtils.class.getDeclaredField("EXPIRE_HOURS");
        hours.setAccessible(true);
        hours.set(null, 4);
    }

    @BeforeEach
    void resetAttributes() {
        // 确保每例独立（SECRET 静态共享，但用例间值一致）
    }

    private MockHttpServletRequest req(String uri, String token) {
        MockHttpServletRequest r = new MockHttpServletRequest("GET", uri);
        r.setRequestURI(uri);
        if (token != null) r.addHeader("token", token);
        return r;
    }

    @Test
    void no_token_throws_unauthorized() {
        assertThrows(UnauthorizedException.class,
                () -> interceptor.preHandle(req("/user/findAll", null), response, new Object()),
                "无 token 必须抛 UnauthorizedException（→HTTP 401）");
    }

    @Test
    void invalid_token_throws_unauthorized() {
        assertThrows(UnauthorizedException.class,
                () -> interceptor.preHandle(req("/user/findAll", "bad.token.value"), response, new Object()),
                "坏 token 必须抛 UnauthorizedException（→HTTP 401）");
    }

    @Test
    void valid_token_passes_and_injects_identity() throws Exception {
        String token = JwtTokenUtils.genToken(1, "user");
        MockHttpServletRequest r = req("/user/findAll", token);
        assertTrue(interceptor.preHandle(r, response, new Object()));
        assertEquals(1, r.getAttribute("userId"));
        assertEquals("user", r.getAttribute("userRole"));
    }

    @Test
    void role_insufficient_stays_business_error_not_unauthorized() {
        String userToken = JwtTokenUtils.genToken(1, "user");
        // 普通用户访问 /admin/**：已认证但角色不足 → CustomException（200 业务错误），不是 401 语义
        assertThrows(CustomException.class,
                () -> interceptor.preHandle(req("/admin/findAll/1", userToken), response, new Object()));
        assertNotEquals(UnauthorizedException.class,
                assertThrows(Exception.class,
                        () -> interceptor.preHandle(req("/admin/findAll/1", userToken), response, new Object())).getClass(),
                "角色不足不得映射为 401");
    }
    @Test
    void admin_only_annotation_denies_user_role() throws Exception {
        class T { @AdminOnly void m() {} }
        org.springframework.web.method.HandlerMethod hm =
                new org.springframework.web.method.HandlerMethod(new T(), T.class.getDeclaredMethod("m"));
        String userToken = JwtTokenUtils.genToken(1, "user");
        MockHttpServletRequest r = req("/assistant/ask", userToken);
        assertThrows(CustomException.class, () -> interceptor.preHandle(r, response, hm),
                "@AdminOnly 接口对非管理员必须抛业务错误");
    }

    @Test
    void admin_only_annotation_allows_admin() throws Exception {
        class T { @AdminOnly void m() {} }
        org.springframework.web.method.HandlerMethod hm =
                new org.springframework.web.method.HandlerMethod(new T(), T.class.getDeclaredMethod("m"));
        String adminToken = JwtTokenUtils.genToken(1, "admin");
        MockHttpServletRequest r = req("/assistant/ask", adminToken);
        assertTrue(interceptor.preHandle(r, response, hm));
    }

}
