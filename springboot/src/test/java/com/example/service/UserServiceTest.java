package com.example.service;

import com.example.common.JwtTokenUtils;
import com.example.common.PasswordHashes;
import com.example.dao.UserDao;
import com.example.dto.UserSaveRequest;
import com.example.entity.User;
import com.example.exception.CustomException;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;

import java.lang.reflect.Field;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/**
 * 账号写路径：登录、资料更新白名单、密码规则、随机重置。
 * 口令比对与失败计数在 LoginAttemptService（此处打桩）；JwtTokenUtils 为静态密钥设计，测试前用反射注入测试密钥。
 */
@ExtendWith(MockitoExtension.class)
class UserServiceTest {

    @Mock
    private UserDao userDao;

    @Mock
    private LoginAttemptService loginAttemptService;

    @Mock
    private com.example.dao.ReservationDao reservationDao;

    @Mock
    private com.example.dao.FeedbackDao feedbackDao;

    @Mock
    private ReservationSettler settler;

    @Spy
    private org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder passwordEncoder =
            new org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder();

    @InjectMocks
    private UserService userService;

    @BeforeAll
    static void initJwtSecret() throws Exception {
        Field secret = JwtTokenUtils.class.getDeclaredField("SECRET");
        secret.setAccessible(true);
        secret.set(null, "unit-test-secret");
        Field hours = JwtTokenUtils.class.getDeclaredField("EXPIRE_HOURS");
        hours.setAccessible(true);
        hours.set(null, 4);
    }

    private User dbUser(String storedPassword) {
        User u = new User();
        u.setId(1);
        u.setUsername("20230001");
        u.setPassword(storedPassword);
        u.setNickname("张三");
        u.setRole("student");
        return u;
    }

    private User loginRequest(String username, String password) {
        User u = new User();
        u.setUsername(username);
        u.setPassword(password);
        return u;
    }

    private UserSaveRequest profileRequest() {
        UserSaveRequest req = new UserSaveRequest();
        req.setId(1);
        req.setNickname("新昵称");
        req.setSex("女");
        req.setAge(21);
        req.setPhone("13800138000");
        req.setAvatar("/files/0b1c2d3e-4f50-4a61-7b82-930405060748.png");
        req.setEmail("reader@example.com");
        return req;
    }

    // ---------- 登录 ----------

    @Test
    void login_bcryptHash_matchesWithoutUpgrade() {
        String stored = passwordEncoder.encode("123456");
        when(userDao.findByName("20230001")).thenReturn(dbUser(stored));

        User result = userService.login(loginRequest("20230001", "123456"));

        assertNotNull(result.getToken());
        assertNull(result.getPassword(), "响应不得回传密码");
        // 口令比对统一交给 LoginAttemptService，传入的是库里的哈希原文
        verify(loginAttemptService).check("user", "20230001", "123456", stored);
        verify(userDao, never()).updateByPrimaryKeySelective(any()); // 无需升级
    }

    @Test
    void login_legacyPlaintext_upgradesToHash() {
        when(userDao.findByName("20230001")).thenReturn(dbUser("123456")); // 存量明文

        userService.login(loginRequest("20230001", "123456"));

        ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
        verify(userDao).updateByPrimaryKeySelective(captor.capture());
        assertTrue(PasswordHashes.isBcrypt(captor.getValue().getPassword()), "应回写完整格式的 BCrypt 哈希");
        assertTrue(passwordEncoder.matches("123456", captor.getValue().getPassword()));
    }

    @Test
    void login_wrongPassword_throws() {
        String stored = passwordEncoder.encode("123456"); // 预计算：不得在 thenReturn 内调用 spy 方法
        when(userDao.findByName("20230001")).thenReturn(dbUser(stored));
        doThrow(new CustomException("用户名或密码输入错误"))
                .when(loginAttemptService).check(eq("user"), eq("20230001"), eq("wrong"), anyString());
        CustomException e = assertThrows(CustomException.class,
                () -> userService.login(loginRequest("20230001", "wrong")));
        assertEquals("用户名或密码输入错误", e.getMsg());
    }

    @Test
    void login_userNotFound_goesThroughSameCheck() {
        when(userDao.findByName("ghost")).thenReturn(null);
        doThrow(new CustomException("用户名或密码输入错误"))
                .when(loginAttemptService).check("user", null, "123456", null);
        assertThrows(CustomException.class, () -> userService.login(loginRequest("ghost", "123456")));
    }

    @Test
    void login_trimsUsernameBeforeLookup() {
        String stored = passwordEncoder.encode("123456"); // 预计算：不得在 thenReturn 内调用 spy 方法
        when(userDao.findByName("20230001")).thenReturn(dbUser(stored));
        userService.login(loginRequest("  20230001 ", "123456"));
        verify(loginAttemptService).check(eq("user"), eq("20230001"), eq("123456"), anyString());
    }

    @Test
    void login_blankInput_throwsBeforeTouchingDb() {
        assertThrows(CustomException.class, () -> userService.login(loginRequest("  ", "123456")));
        assertThrows(CustomException.class, () -> userService.login(loginRequest("20230001", "   ")));
        verifyNoInteractions(userDao, loginAttemptService);
    }

    // ---------- 资料更新白名单 ----------

    @Test
    void updateProfile_writesOnlyWhitelistedColumns_andNeverPasswordOrRole() {
        when(userDao.selectByPrimaryKey(1)).thenReturn(dbUser("stored-hash"));
        UserSaveRequest req = profileRequest();
        req.setUsername("hacker");
        req.setPassword("attacker-chosen");
        req.setRole("admin");

        userService.updateProfile(req, false);

        ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
        verify(userDao).updateByPrimaryKeySelective(captor.capture());
        User written = captor.getValue();
        assertEquals("新昵称", written.getNickname(), "昵称生效");
        assertEquals("13800138000", written.getPhone());
        assertNull(written.getPassword(), "普通用户提交的 password 不得进入写库对象");
        assertNull(written.getRole(), "普通用户提交的 role 不得进入写库对象");
        assertNull(written.getUsername(), "普通用户提交的 username 不得进入写库对象");
    }

    @Test
    void updateProfile_adminMayChangeRoleAndUsername_withDuplicateCheck() {
        when(userDao.selectByPrimaryKey(1)).thenReturn(dbUser("stored-hash"));
        when(userDao.findByName("newname")).thenReturn(null);
        UserSaveRequest req = profileRequest();
        req.setUsername(" newname ");
        req.setRole("TEACHER");
        req.setPassword("ignored-even-for-admin");

        userService.updateProfile(req, true);

        ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
        verify(userDao).updateByPrimaryKeySelective(captor.capture());
        assertEquals("newname", captor.getValue().getUsername());
        assertEquals("teacher", captor.getValue().getRole(), "角色统一存小写");
        assertNull(captor.getValue().getPassword(), "管理员编辑资料也不能改密码");
    }

    @Test
    void updateProfile_duplicateUsernameRejected() {
        User other = dbUser("stored-hash");
        other.setId(2);
        when(userDao.selectByPrimaryKey(1)).thenReturn(dbUser("stored-hash"));
        when(userDao.findByName("20230001")).thenReturn(other);
        UserSaveRequest req = profileRequest();
        req.setUsername("20230001");
        CustomException e = assertThrows(CustomException.class, () -> userService.updateProfile(req, true));
        assertTrue(e.getMsg().contains("已存在"), e.getMsg());
        verify(userDao, never()).updateByPrimaryKeySelective(any());
    }

    @Test
    void updateProfile_rejectsInvalidPhone() {
        when(userDao.selectByPrimaryKey(1)).thenReturn(dbUser("stored-hash"));
        UserSaveRequest req = profileRequest();
        req.setPhone("12345");
        CustomException e = assertThrows(CustomException.class, () -> userService.updateProfile(req, false));
        assertTrue(e.getMsg().contains("11 位"), e.getMsg());
        verify(userDao, never()).updateByPrimaryKeySelective(any());
    }

    @Test
    void updateProfile_rejectsInvalidEmailAndAge() {
        when(userDao.selectByPrimaryKey(1)).thenReturn(dbUser("stored-hash"));
        UserSaveRequest badEmail = profileRequest();
        badEmail.setEmail("not-an-email");
        assertThrows(CustomException.class, () -> userService.updateProfile(badEmail, false));
        UserSaveRequest badAge = profileRequest();
        badAge.setAge(999);
        CustomException e = assertThrows(CustomException.class, () -> userService.updateProfile(badAge, false));
        assertTrue(e.getMsg().contains("年龄"), e.getMsg());
        verify(userDao, never()).updateByPrimaryKeySelective(any());
    }

    @Test
    void updateProfile_ignoresAvatarThatIsNotAServerIssuedPath() {
        when(userDao.selectByPrimaryKey(1)).thenReturn(dbUser("stored-hash"));
        UserSaveRequest req = profileRequest();
        req.setAvatar("https://evil.example/track.png");
        userService.updateProfile(req, false);
        ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
        verify(userDao).updateByPrimaryKeySelective(captor.capture());
        assertNull(captor.getValue().getAvatar(), "外部地址不得写入头像字段");
    }

    @Test
    void updateProfile_unknownUserRejected() {
        when(userDao.selectByPrimaryKey(404)).thenReturn(null);
        UserSaveRequest req = profileRequest();
        req.setId(404);
        assertThrows(CustomException.class, () -> userService.updateProfile(req, false));
        verify(userDao, never()).updateByPrimaryKeySelective(any());
    }

    // ---------- 注册 / 建号 ----------

    private UserSaveRequest registerRequest() {
        UserSaveRequest req = new UserSaveRequest();
        req.setUsername("newreader");
        req.setPassword("reader123");
        req.setRole("STUDENT");
        return req;
    }

    @Test
    void register_requiresPassword() {
        UserSaveRequest req = registerRequest();
        req.setPassword(null);
        CustomException e = assertThrows(CustomException.class, () -> userService.register(req));
        assertEquals("请设置密码", e.getMsg(), "不再有默认口令");
        req.setPassword("12345");
        assertThrows(CustomException.class, () -> userService.register(req), "过短口令被拒");
        req.setPassword("     ");
        assertThrows(CustomException.class, () -> userService.register(req), "空白口令被拒");
        verify(userDao, never()).insertSelective(any());
    }

    @Test
    void register_storesHashAndLowercasedRole() {
        when(userDao.findByName("newreader")).thenReturn(null);
        userService.register(registerRequest());
        ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
        verify(userDao).insertSelective(captor.capture());
        User saved = captor.getValue();
        assertTrue(passwordEncoder.matches("reader123", saved.getPassword()), "库里必须是哈希");
        assertEquals("student", saved.getRole(), "注册页提交大写，统一存小写");
        assertEquals("newreader", saved.getNickname(), "没填昵称时默认用用户名");
        assertEquals("/files/default-avatar.png", saved.getAvatar(), "默认头像是相对路径");
    }

    @Test
    void register_cannotSelfAssignAdminRole() {
        UserSaveRequest req = registerRequest();
        req.setRole("ADMIN");
        CustomException e = assertThrows(CustomException.class, () -> userService.register(req));
        assertEquals("角色取值不合法", e.getMsg());
        verify(userDao, never()).insertSelective(any());
    }

    @Test
    void register_duplicateUsernameRejected() {
        when(userDao.findByName("newreader")).thenReturn(dbUser("x"));
        assertThrows(CustomException.class, () -> userService.register(registerRequest()));
        verify(userDao, never()).insertSelective(any());
    }

    // ---------- 改密 / 重置 ----------

    @Test
    void changePassword_wrongOldPassword_leavesHashUntouched() {
        String stored = passwordEncoder.encode("old-pass"); // 预计算：不得在 thenReturn 内调用 spy 方法
        when(userDao.selectByPrimaryKey(1)).thenReturn(dbUser(stored));
        CustomException e = assertThrows(CustomException.class,
                () -> userService.changePassword(1, "wrong-old", "new-pass-1"));
        assertEquals("原密码输入错误", e.getMsg());
        verify(userDao, never()).updateByPrimaryKeySelective(any());
    }

    @Test
    void changePassword_enforcesRuleOnNewPassword() {
        String stored = passwordEncoder.encode("old-pass"); // 预计算：不得在 thenReturn 内调用 spy 方法
        when(userDao.selectByPrimaryKey(1)).thenReturn(dbUser(stored));
        assertThrows(CustomException.class, () -> userService.changePassword(1, "old-pass", "123"));
        verify(userDao, never()).updateByPrimaryKeySelective(any());
    }

    @Test
    void resetPassword_isRandomAndStoredAsHash() {
        when(userDao.selectByPrimaryKey(1)).thenReturn(dbUser("stored-hash"));
        String first = userService.resetPassword(1);
        String second = userService.resetPassword(1);
        assertNotEquals(first, second, "两次重置的口令必须不同");
        assertEquals(PasswordHashes.RANDOM_LENGTH, first.length());
        assertTrue(PasswordHashes.isValidPassword(first), "随机口令本身要满足口令规则");
        ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
        verify(userDao, times(2)).updateByPrimaryKeySelective(captor.capture());
        for (User written : captor.getAllValues()) {
            assertTrue(PasswordHashes.isBcrypt(written.getPassword()), "库里必须是完整格式的哈希");
            assertFalse(written.getPassword().contains(first), "库里不得出现明文");
        }
    }

    @Test
    void resetPassword_unknownUserRejected() {
        when(userDao.selectByPrimaryKey(404)).thenReturn(null);
        assertThrows(CustomException.class, () -> userService.resetPassword(404));
    }

    @Test
    void updateEmail_validatesFormat() {
        assertThrows(CustomException.class, () -> userService.updateEmail(1, "not-an-email"));
        userService.updateEmail(1, "reader@example.com");
        ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
        verify(userDao).updateByPrimaryKeySelective(captor.capture());
        assertEquals("reader@example.com", captor.getValue().getEmail());
        assertNull(captor.getValue().getPassword());
    }

    @Test
    void delete_settlesActiveReservationsAndAnonymisesFeedbackBeforeRemovingUser() {
        com.example.entity.Reservation active = new com.example.entity.Reservation();
        active.setId(50);
        active.setUserId(1);
        active.setSeatId(7);
        active.setStatus(5);
        when(reservationDao.findActiveByUserId(1)).thenReturn(java.util.List.of(active));

        userService.delete(1);

        // 顺序：先结算（释放座位）→ 举报人置空 → 最后才删用户
        InOrder order = inOrder(settler, feedbackDao, userDao);
        order.verify(settler).settle(active, com.example.entity.ReservationStatus.ADMIN_RELEASED, "账号被删除，预约已作废");
        order.verify(feedbackDao).clearReporter(1);
        order.verify(userDao).deleteByPrimaryKey(1);
    }

    @Test
    void delete_withoutActiveReservations_stillClearsReporter() {
        when(reservationDao.findActiveByUserId(2)).thenReturn(java.util.Collections.emptyList());
        userService.delete(2);
        verify(settler, never()).settle(any(), any(), anyString());
        verify(feedbackDao).clearReporter(2);
        verify(userDao).deleteByPrimaryKey(2);
    }

    @Test
    void entityToString_neverContainsPassword() {
        User user = dbUser("plain-secret-password");
        assertFalse(user.toString().contains("plain-secret-password"), "实体字符串化不得带出口令");
        com.example.entity.Admin admin = new com.example.entity.Admin();
        admin.setPassword("admin-secret-password");
        assertFalse(admin.toString().contains("admin-secret-password"));
    }
}
