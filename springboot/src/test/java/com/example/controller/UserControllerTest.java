package com.example.controller;

import com.example.common.AuthContext;
import com.example.common.AuthPrincipal;
import com.example.common.JwtTokenUtils;
import com.example.common.Result;
import com.example.dto.UserSaveRequest;
import com.example.entity.User;
import com.example.exception.CustomException;
import com.example.service.UserService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.lang.reflect.Field;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** 用户接口层：日志不带凭据、验证码一次性、越权拦截 */
@ExtendWith({MockitoExtension.class, OutputCaptureExtension.class})
@MockitoSettings(strictness = Strictness.LENIENT)
class UserControllerTest {

    @Mock
    private UserService userService;

    @Mock
    private StringRedisTemplate redis;

    @Mock
    private ValueOperations<String, String> valueOps;

    @InjectMocks
    private UserController controller;

    @AfterEach
    void clearStatics() throws Exception {
        Field userServiceField = JwtTokenUtils.class.getDeclaredField("staticUserService");
        userServiceField.setAccessible(true);
        userServiceField.set(null, null);
        Field redisField = JwtTokenUtils.class.getDeclaredField("staticRedis");
        redisField.setAccessible(true);
        redisField.set(null, null);
        RequestContextHolder.resetRequestAttributes();
    }

    // ---------- 凭据不进日志 ----------

    @Test
    void register_neverPrintsThePassword(CapturedOutput output) {
        UserSaveRequest req = new UserSaveRequest();
        req.setUsername("reader01");
        req.setPassword("Sup3rSecret!");

        controller.register(req);

        assertFalse(output.getAll().contains("Sup3rSecret!"), "注册流程的任何输出里都不得出现密码");
        assertFalse(req.toString().contains("Sup3rSecret!"), "请求对象的字符串化也不得带出密码");
    }

    @Test
    void login_neverPrintsThePasswordOrCaptcha(CapturedOutput output) {
        when(redis.opsForValue()).thenReturn(valueOps);
        when(valueOps.get("captcha:k1")).thenReturn("ab12");
        User user = new User();
        user.setUsername("reader01");
        user.setPassword("Sup3rSecret!");
        user.setVerCode("ab12");

        controller.login(user, "k1");

        assertFalse(output.getAll().contains("Sup3rSecret!"));
        assertFalse(output.getAll().contains("ab12"), "验证码同样属于凭据");
    }

    @Test
    void entityToStringExcludesSecrets() {
        User user = new User();
        user.setPassword("hash-value");
        user.setNewPassword("new-plain-value");
        user.setVerCode("ab12");
        user.setToken("jwt-value");
        String text = user.toString();
        assertFalse(text.contains("hash-value"));
        assertFalse(text.contains("new-plain-value"));
        assertFalse(text.contains("ab12"));
        assertFalse(text.contains("jwt-value"));
    }

    // ---------- 验证码一次性 ----------

    private User loginRequest(String verCode) {
        User user = new User();
        user.setUsername("reader01");
        user.setPassword("pw-123456");
        user.setVerCode(verCode);
        return user;
    }

    @Test
    void login_missingCaptchaRejected() {
        assertEquals("-1", controller.login(loginRequest(null), "k1").getCode());
        assertEquals("-1", controller.login(loginRequest(""), "k1").getCode());
        verifyNoInteractions(redis);
    }

    @Test
    void login_expiredCaptchaRejected() {
        when(redis.opsForValue()).thenReturn(valueOps);
        when(valueOps.get("captcha:k1")).thenReturn(null);
        Result result = controller.login(loginRequest("ab12"), "k1");
        assertEquals("验证码不正确或已过期", result.getMsg());
        verify(userService, never()).login(any());
    }

    @Test
    void login_wrongCaptchaIsConsumedImmediately() {
        when(redis.opsForValue()).thenReturn(valueOps);
        when(valueOps.get("captcha:k1")).thenReturn("ab12");
        Result result = controller.login(loginRequest("zzzz"), "k1");
        assertEquals("验证码不正确或已过期", result.getMsg());
        verify(redis).delete("captcha:k1");
        verify(userService, never()).login(any());
    }

    @Test
    void login_correctCaptchaIsCaseInsensitiveAndConsumed() {
        when(redis.opsForValue()).thenReturn(valueOps);
        when(valueOps.get("captcha:k1")).thenReturn("ab12");
        User logged = new User();
        logged.setId(1);
        when(userService.login(any())).thenReturn(logged);

        Result result = controller.login(loginRequest("AB12"), "k1");

        assertEquals("0", result.getCode());
        verify(redis).delete("captcha:k1");
    }

    @Test
    void login_redisDownIsReported() {
        when(redis.opsForValue()).thenThrow(new IllegalStateException("redis down"));
        Result result = controller.login(loginRequest("ab12"), "k1");
        assertTrue(result.getMsg().contains("暂不可用"), result.getMsg());
        verify(userService, never()).login(any());
    }

    // ---------- 新建与资料更新的权限 ----------

    private MockHttpServletRequest asUser(int id) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute(AuthContext.ATTRIBUTE, AuthPrincipal.of("user", id));
        return request;
    }

    private MockHttpServletRequest asAdmin(int id) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute(AuthContext.ATTRIBUTE, AuthPrincipal.of("admin", id));
        return request;
    }

    @Test
    void save_nonAdminCannotCreate() {
        Result result = controller.save(new UserSaveRequest(), asUser(1));
        assertEquals("无权创建用户", result.getMsg());
        verify(userService, never()).create(any());
    }

    @Test
    void save_adminCreates() {
        UserSaveRequest req = new UserSaveRequest();
        req.setUsername("newbie");
        req.setPassword("pw-123456");
        assertEquals("0", controller.save(req, asAdmin(1)).getCode());
        verify(userService).create(req);
    }

    @Test
    void save_nonAdminCannotUpdateSomeoneElse() {
        UserSaveRequest req = new UserSaveRequest();
        req.setId(2);
        Result result = controller.save(req, asUser(1));
        assertEquals("只能修改自己的资料", result.getMsg());
        verify(userService, never()).updateProfile(any(), anyBoolean());
    }

    @Test
    void save_userUpdatesSelfWithoutAdminRights() {
        UserSaveRequest req = new UserSaveRequest();
        req.setId(1);
        req.setPassword("attacker-chosen");
        req.setRole("admin");
        assertEquals("0", controller.save(req, asUser(1)).getCode());
        verify(userService).updateProfile(req, false);
        verify(userService, never()).create(any());
    }

    @Test
    void save_adminUpdatesWithAdminRights() {
        UserSaveRequest req = new UserSaveRequest();
        req.setId(2);
        controller.save(req, asAdmin(1));
        verify(userService).updateProfile(req, true);
    }

    @ParameterizedTest
    @CsvSource({"'', 'new-pass-1', 原密码不能为空", "old-pass, '', 新密码不能为空"})
    void updatePassword_requiresBothPasswords(String oldPassword, String newPassword, String message) {
        User body = new User();
        body.setPassword(oldPassword.isEmpty() ? null : oldPassword);
        body.setNewPassword(newPassword.isEmpty() ? null : newPassword);
        assertEquals(message, controller.updatePassword(body).getMsg());
        verify(userService, never()).changePassword(any(), any(), any());
    }

    @Test
    void updatePassword_usesTheAuthenticatedUserAndDelegatesVerification() throws Exception {
        MockHttpServletRequest request = asUser(1);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        Field f = JwtTokenUtils.class.getDeclaredField("staticUserService");
        f.setAccessible(true);
        f.set(null, userService);
        User current = new User();
        current.setId(1);
        when(userService.findById(1)).thenReturn(current);
        User body = new User();
        body.setPassword("old-pass");
        body.setNewPassword("new-pass-1");

        Result result = controller.updatePassword(body);

        assertEquals("0", result.getCode());
        // 原密码由服务层复核，控制器不参与比对
        verify(userService).changePassword(1, "old-pass", "new-pass-1");
    }

    @Test
    void updatePassword_wrongOldPasswordIsReported() throws Exception {
        MockHttpServletRequest request = asUser(1);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        Field f = JwtTokenUtils.class.getDeclaredField("staticUserService");
        f.setAccessible(true);
        f.set(null, userService);
        User current = new User();
        current.setId(1);
        when(userService.findById(1)).thenReturn(current);
        doThrow(new CustomException("原密码输入错误"))
                .when(userService).changePassword(1, "wrong", "new-pass-1");
        User body = new User();
        body.setPassword("wrong");
        body.setNewPassword("new-pass-1");
        assertThrows(CustomException.class, () -> controller.updatePassword(body));
    }

    @Test
    void save_adminCannotBeMistakenForAUserById() {
        // 管理员 2 号与读者 2 号编号相同：更新资料时按身份类型判断，而不是按编号
        UserSaveRequest req = new UserSaveRequest();
        req.setId(2);
        Result result = controller.save(req, asAdmin(2));
        assertEquals("0", result.getCode());
        verify(userService).updateProfile(req, true);
        verify(userService, never()).updateProfile(req, false);
    }

    @Test
    void updateEmail_adminTokenIsNotAReader() {
        User body = new User();
        body.setEmail("reader@example.com");
        assertEquals("未登录或会话已过期", controller.updateEmail(body, asAdmin(1)).getMsg());
        verify(userService, never()).updateEmail(any(), any());
    }

    @Test
    void updateEmail_requiresLogin() {
        MockHttpServletRequest anonymous = new MockHttpServletRequest();
        assertEquals("未登录或会话已过期", controller.updateEmail(new User(), anonymous).getMsg());
        verify(userService, never()).updateEmail(any(), any());
    }

    @Test
    void updateEmail_delegatesToService() {
        User body = new User();
        body.setEmail("reader@example.com");
        assertEquals("0", controller.updateEmail(body, asUser(1)).getCode());
        verify(userService).updateEmail(1, "reader@example.com");
    }
}
