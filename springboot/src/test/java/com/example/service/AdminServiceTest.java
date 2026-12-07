package com.example.service;

import com.example.common.PasswordHashes;
import com.example.dao.AdminDao;
import com.example.dto.AdminProfileUpdateRequest;
import com.example.entity.Admin;
import com.example.exception.CustomException;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.web.multipart.MultipartFile;

import java.lang.reflect.Field;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/** 管理员账号：头像更新不再回写整条记录（否则会二次哈希密码）、改密入口、登录走统一的失败保护 */
@ExtendWith(MockitoExtension.class)
class AdminServiceTest {

    @Mock
    private AdminDao adminDao;

    @Mock
    private LoginAttemptService loginAttemptService;

    @Mock
    private AvatarFileService avatarFileService;

    @Spy
    private BCryptPasswordEncoder passwordEncoder = new BCryptPasswordEncoder();

    @InjectMocks
    private AdminService adminService;

    @BeforeAll
    static void initJwtSecret() throws Exception {
        // JwtTokenUtils 为静态密钥设计：登录成功时要签发令牌，测试前注入测试密钥
        Field secret = com.example.common.JwtTokenUtils.class.getDeclaredField("SECRET");
        secret.setAccessible(true);
        secret.set(null, "unit-test-secret");
        Field hours = com.example.common.JwtTokenUtils.class.getDeclaredField("EXPIRE_HOURS");
        hours.setAccessible(true);
        hours.set(null, 4);
    }

    private Admin dbAdmin(String storedPassword) {
        Admin a = new Admin();
        a.setId(1);
        a.setUsername("admin");
        a.setPassword(storedPassword);
        a.setNickname("管理员");
        a.setAvatar("/files/old.png");
        return a;
    }

    @Test
    void updateAvatar_writesOnlyTheAvatarColumn() {
        when(avatarFileService.store(any())).thenReturn("/files/new.png");

        String avatar = adminService.updateAvatar(1, mock(MultipartFile.class));

        assertEquals("/files/new.png", avatar);
        ArgumentCaptor<Admin> captor = ArgumentCaptor.forClass(Admin.class);
        verify(adminDao).updateByPrimaryKeySelective(captor.capture());
        Admin written = captor.getValue();
        assertEquals(1, written.getId());
        assertEquals("/files/new.png", written.getAvatar());
        assertNull(written.getPassword(), "换头像不得触碰密码列——否则哈希会被再哈希一次，账号从此登录不了");
        assertNull(written.getUsername());
        assertNull(written.getRole());
    }

    @Test
    void updateAvatar_propagatesRejectionOfNonImage() {
        when(avatarFileService.store(any())).thenThrow(new CustomException("只支持 JPG、PNG、GIF 格式的图片"));
        assertThrows(CustomException.class, () -> adminService.updateAvatar(1, mock(MultipartFile.class)));
        verify(adminDao, never()).updateByPrimaryKeySelective(any());
    }

    @Test
    void updateProfile_writesOnlyNicknameAndAvatar() {
        when(adminDao.selectByPrimaryKey(1)).thenReturn(dbAdmin("stored-hash"));
        AdminProfileUpdateRequest req = new AdminProfileUpdateRequest();
        req.setNickname("新昵称");
        req.setAvatar("/files/new.png");

        adminService.updateProfile(1, req);

        ArgumentCaptor<Admin> captor = ArgumentCaptor.forClass(Admin.class);
        verify(adminDao).updateByPrimaryKeySelective(captor.capture());
        Admin written = captor.getValue();
        assertEquals("新昵称", written.getNickname());
        assertEquals("/files/new.png", written.getAvatar());
        assertNull(written.getPassword(), "资料更新入口不碰密码");
        assertNull(written.getUsername(), "用户名不在更新范围内");
    }

    @Test
    void updateProfile_ignoresExternalAvatarUrl() {
        when(adminDao.selectByPrimaryKey(1)).thenReturn(dbAdmin("stored-hash"));
        AdminProfileUpdateRequest req = new AdminProfileUpdateRequest();
        req.setAvatar("https://evil.example/x.png");
        adminService.updateProfile(1, req);
        ArgumentCaptor<Admin> captor = ArgumentCaptor.forClass(Admin.class);
        verify(adminDao).updateByPrimaryKeySelective(captor.capture());
        assertNull(captor.getValue().getAvatar());
    }

    @Test
    void updateProfile_unknownAdminRejected() {
        when(adminDao.selectByPrimaryKey(404)).thenReturn(null);
        assertThrows(CustomException.class, () -> adminService.updateProfile(404, new AdminProfileUpdateRequest()));
        verify(adminDao, never()).updateByPrimaryKeySelective(any());
    }

    @Test
    void changePassword_requiresCorrectOldPassword() {
        String stored = passwordEncoder.encode("old-pass"); // 预计算：不得在 thenReturn 内调用 spy 方法
        when(adminDao.selectByPrimaryKey(1)).thenReturn(dbAdmin(stored));
        CustomException e = assertThrows(CustomException.class,
                () -> adminService.changePassword(1, "wrong-old", "new-pass-1"));
        assertEquals("原密码输入错误", e.getMsg());
        verify(adminDao, never()).updateByPrimaryKeySelective(any());
    }

    @Test
    void changePassword_enforcesRuleAndStoresHash() {
        String stored = passwordEncoder.encode("old-pass"); // 预计算：不得在 thenReturn 内调用 spy 方法
        when(adminDao.selectByPrimaryKey(1)).thenReturn(dbAdmin(stored));
        assertThrows(CustomException.class, () -> adminService.changePassword(1, "old-pass", "123"));
        verify(adminDao, never()).updateByPrimaryKeySelective(any());

        adminService.changePassword(1, "old-pass", "new-pass-1");
        ArgumentCaptor<Admin> captor = ArgumentCaptor.forClass(Admin.class);
        verify(adminDao).updateByPrimaryKeySelective(captor.capture());
        assertTrue(passwordEncoder.matches("new-pass-1", captor.getValue().getPassword()));
    }

    @Test
    void login_delegatesPasswordCheckToAttemptService() {
        String stored = passwordEncoder.encode("correct-pw"); // 预计算：不得在 thenReturn 内调用 spy 方法
        when(adminDao.findByName("admin")).thenReturn(dbAdmin(stored));
        Admin request = new Admin();
        request.setUsername(" admin ");
        request.setPassword("correct-pw");

        Admin result = adminService.login(request);

        verify(loginAttemptService).check("admin", "admin", "correct-pw", stored);
        assertNotNull(result.getToken());
        assertNull(result.getPassword(), "响应不回传密码");
        verify(adminDao, never()).updateByPrimaryKeySelective(any());
    }

    @Test
    void login_upgradesLegacyPlaintext() {
        when(adminDao.findByName("admin")).thenReturn(dbAdmin("plain-pw"));
        Admin request = new Admin();
        request.setUsername("admin");
        request.setPassword("plain-pw");
        adminService.login(request);
        ArgumentCaptor<Admin> captor = ArgumentCaptor.forClass(Admin.class);
        verify(adminDao).updateByPrimaryKeySelective(captor.capture());
        assertTrue(PasswordHashes.isBcrypt(captor.getValue().getPassword()));
    }

    @Test
    void login_blankInputRejectedBeforeLookup() {
        Admin noUser = new Admin();
        noUser.setPassword("x");
        Admin noPassword = new Admin();
        noPassword.setUsername("admin");
        assertThrows(CustomException.class, () -> adminService.login(noUser));
        assertThrows(CustomException.class, () -> adminService.login(noPassword));
        assertThrows(CustomException.class, () -> adminService.login(null));
        verifyNoInteractions(adminDao, loginAttemptService);
    }

    @Test
    void delete_unknownAdminRejected() {
        when(adminDao.selectByPrimaryKey(404)).thenReturn(null);
        assertThrows(CustomException.class, () -> adminService.delete(404));
        verify(adminDao, never()).deleteByPrimaryKey(any());
    }

    @Test
    void login_unknownUser_goesThroughSameCheck() {
        when(adminDao.findByName("ghost")).thenReturn(null);
        doThrow(new CustomException("用户名或密码输入错误"))
                .when(loginAttemptService).check(eq("admin"), isNull(), eq("x"), isNull());
        Admin request = new Admin();
        request.setUsername("ghost");
        request.setPassword("x");
        assertThrows(CustomException.class, () -> adminService.login(request));
    }
}
