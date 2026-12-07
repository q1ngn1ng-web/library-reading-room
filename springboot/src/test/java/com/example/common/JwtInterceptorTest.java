package com.example.common;

import com.auth0.jwt.JWT;
import com.auth0.jwt.algorithms.Algorithm;
import com.example.exception.CustomException;
import com.example.exception.UnauthorizedException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.servlet.resource.ResourceHttpRequestHandler;

import java.lang.reflect.Field;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 认证语义单测：无令牌 / 令牌无效 / 令牌已吊销 → UnauthorizedException（→HTTP 401）；
 * 角色不足仍是 200 业务错误；公开入口不要求令牌；默认全拦。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class JwtInterceptorTest {

    private static final String VERSION_KEY = "auth:pwdv:user:1";

    private final JwtInterceptor interceptor = new JwtInterceptor();
    private final MockHttpServletResponse response = new MockHttpServletResponse();

    @Mock
    private StringRedisTemplate redis;

    @Mock
    private ValueOperations<String, String> valueOps;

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
    void bindMockRedis() throws Exception {
        // JwtTokenUtils 的静态 Redis 句柄只在"口令版本"相关用例里用到；这里统一接到打桩对象上
        Field f = JwtTokenUtils.class.getDeclaredField("staticRedis");
        f.setAccessible(true);
        f.set(null, redis);
        when(redis.opsForValue()).thenReturn(valueOps);
    }

    @AfterEach
    void unbindMockRedis() throws Exception {
        Field f = JwtTokenUtils.class.getDeclaredField("staticRedis");
        f.setAccessible(true);
        f.set(null, null);
    }

    private MockHttpServletRequest req(String method, String uri, String token) {
        MockHttpServletRequest r = new MockHttpServletRequest(method, uri);
        r.setRequestURI(uri);
        if (token != null) r.addHeader("token", token);
        return r;
    }

    // ---------- 基础认证 ----------

    @Test
    void no_token_throws_unauthorized() {
        assertThrows(UnauthorizedException.class,
                () -> interceptor.preHandle(req("GET", "/user/findAll", null), response, new Object()),
                "无 token 必须抛 UnauthorizedException（→HTTP 401）");
    }

    @Test
    void invalid_token_throws_unauthorized() {
        assertThrows(UnauthorizedException.class,
                () -> interceptor.preHandle(req("GET", "/user/findAll", "bad.token.value"), response, new Object()),
                "坏 token 必须抛 UnauthorizedException（→HTTP 401）");
    }

    @Test
    void token_in_query_string_is_no_longer_accepted() {
        String token = JwtTokenUtils.genToken(1, "user");
        MockHttpServletRequest r = req("GET", "/user/findAll", null);
        r.setParameter("token", token);
        assertThrows(UnauthorizedException.class, () -> interceptor.preHandle(r, response, new Object()),
                "令牌只认请求头：URL 上的令牌会进访问日志与浏览器历史");
    }

    @Test
    void valid_token_passes_and_injects_identity() throws Exception {
        String token = JwtTokenUtils.genToken(1, "user");
        MockHttpServletRequest r = req("GET", "/user/findAll", token);
        assertTrue(interceptor.preHandle(r, response, new Object()));
        assertEquals(AuthPrincipal.of("user", 1), AuthContext.current(r), "上下文里放的是'身份类型 + 编号'");
    }

    @Test
    void admin_token_yields_admin_principal() {
        String token = JwtTokenUtils.genToken(7, "admin");
        MockHttpServletRequest r = req("GET", "/admin/dashboard", token);
        assertTrue(interceptor.preHandle(r, response, new Object()));
        AuthPrincipal principal = AuthContext.current(r);
        assertTrue(principal.isAdmin());
        assertEquals(7, principal.getId());
        assertNull(AuthContext.currentUser(r), "管理员不是读者：按读者取身份时必须为空");
    }

    @Test
    void no_principal_for_public_entry() throws Exception {
        MockHttpServletRequest r = req("POST", "/user/login", null);
        assertTrue(interceptor.preHandle(r, response, new Object()));
        assertNull(AuthContext.current(r));
    }

    @Test
    void role_insufficient_stays_business_error_not_unauthorized() {
        String userToken = JwtTokenUtils.genToken(1, "user");
        // 普通用户访问 /admin/**：已认证但角色不足 → CustomException（200 业务错误），不是 401 语义
        assertThrows(CustomException.class,
                () -> interceptor.preHandle(req("GET", "/admin/findAll/1", userToken), response, new Object()));
    }

    @Test
    void admin_only_annotation_denies_user_role() throws Exception {
        class T { @AdminOnly void m() {} }
        org.springframework.web.method.HandlerMethod hm =
                new org.springframework.web.method.HandlerMethod(new T(), T.class.getDeclaredMethod("m"));
        String userToken = JwtTokenUtils.genToken(1, "user");
        MockHttpServletRequest r = req("POST", "/assistant/ask", userToken);
        assertThrows(CustomException.class, () -> interceptor.preHandle(r, response, hm),
                "@AdminOnly 接口对非管理员必须抛业务错误");
    }

    @Test
    void admin_only_annotation_allows_admin() throws Exception {
        class T { @AdminOnly void m() {} }
        org.springframework.web.method.HandlerMethod hm =
                new org.springframework.web.method.HandlerMethod(new T(), T.class.getDeclaredMethod("m"));
        String adminToken = JwtTokenUtils.genToken(1, "admin");
        MockHttpServletRequest r = req("POST", "/assistant/ask", adminToken);
        assertTrue(interceptor.preHandle(r, response, hm));
    }

    // ---------- 默认全拦与公开清单 ----------

    @Test
    void unregistered_path_requires_token_by_default() {
        // 新增控制器没改任何配置：未登录访问直接被拒
        assertThrows(UnauthorizedException.class,
                () -> interceptor.preHandle(req("GET", "/brand/new/endpoint", null), response, new Object()));
    }

    @ParameterizedTest
    @CsvSource({"POST, /user/login", "POST, /user/register", "POST, /admin/login", "GET, /captcha", "GET, /error"})
    void public_entries_need_no_token(String method, String path) throws Exception {
        assertTrue(interceptor.preHandle(req(method, path, null), response, new Object()), method + " " + path);
    }

    @Test
    void static_resources_need_no_token() throws Exception {
        assertTrue(interceptor.preHandle(req("GET", "/favicon.ico", null), response, new ResourceHttpRequestHandler()));
    }

    // ---------- 管理端路径按前缀判断，且不能被写法绕过 ----------

    @Test
    void admin_substring_outside_prefix_is_not_admin_path() throws Exception {
        // 路径中间带 "/admin" 字样、但不在管理端前缀下：按接口自身规则处理，不因子串被误判
        String userToken = JwtTokenUtils.genToken(1, "user");
        assertTrue(interceptor.preHandle(req("GET", "/xadmin/panel", userToken), response, new Object()));
        assertFalse(JwtInterceptor.isAdminPath("/xadmin/panel"));
        assertTrue(JwtInterceptor.isAdminPath("/admin"));
        assertTrue(JwtInterceptor.isAdminPath("/admin/feedback/list"));
    }

    @ParameterizedTest
    @CsvSource({"/admin;x=1/findAll/1", "/%61dmin/findAll/1", "/Admin/./findAll/1"})
    void admin_path_cannot_be_disguised(String rawUri) {
        // 容器解码、规范化之后的路径才是真正用于路由的路径；按原始 URI 做前缀判断会被这些写法绕过
        String userToken = JwtTokenUtils.genToken(1, "user");
        MockHttpServletRequest r = new MockHttpServletRequest("GET", rawUri);
        r.setRequestURI(rawUri);
        r.setServletPath("/admin/findAll/1");
        r.addHeader("token", userToken);
        assertThrows(CustomException.class, () -> interceptor.preHandle(r, response, new Object()),
                rawUri + " 解码后仍是管理端路径，普通用户令牌必须被拒");
    }

    // ---------- 口令版本：改密后旧令牌失效 ----------

    @Test
    void token_issued_before_password_change_is_rejected() {
        when(valueOps.get(VERSION_KEY)).thenReturn("1", "2");
        String token = JwtTokenUtils.genToken(1, "user"); // 签发时口令版本是 1
        // 之后口令被修改，版本变成 2
        assertThrows(UnauthorizedException.class,
                () -> interceptor.preHandle(req("GET", "/user/findAll", token), response, new Object()),
                "改密前签发的令牌访问受保护接口应得 401");
    }

    @Test
    void token_issued_after_password_change_passes() throws Exception {
        when(valueOps.get(VERSION_KEY)).thenReturn("2");
        String token = JwtTokenUtils.genToken(1, "user");
        assertTrue(interceptor.preHandle(req("GET", "/user/findAll", token), response, new Object()));
    }

    @Test
    void legacy_token_without_version_claim_passes_when_nothingChanged() throws Exception {
        // 本次升级前签发的令牌没有 pwdv 声明，按 0 处理：只要没改过口令就不必重新登录
        String legacy = JWT.create().withAudience("1").withClaim("role", "user")
                .sign(Algorithm.HMAC256("unit-test-secret"));
        when(valueOps.get(VERSION_KEY)).thenReturn(null);
        assertTrue(interceptor.preHandle(req("GET", "/user/findAll", legacy), response, new Object()));
    }

    @Test
    void redisDown_doesNotKickUsersOut() throws Exception {
        when(valueOps.get(VERSION_KEY)).thenThrow(new IllegalStateException("redis down"));
        String token = JwtTokenUtils.genToken(1, "user");
        assertTrue(interceptor.preHandle(req("GET", "/user/findAll", token), response, new Object()),
                "Redis 故障时跳过吊销检查（放行），不把所有人踢下线");
    }

    @Test
    void bumpPasswordVersion_incrementsOncePerCall() {
        JwtTokenUtils.bumpPasswordVersion("user", 1);
        JwtTokenUtils.bumpPasswordVersion("user", 1);
        verify(valueOps, times(2)).increment(VERSION_KEY);
    }

    @Test
    void bumpPasswordVersion_survivesRedisDown() {
        when(redis.opsForValue()).thenThrow(new IllegalStateException("redis down"));
        assertDoesNotThrow(() -> JwtTokenUtils.bumpPasswordVersion("user", 1));
    }
}
