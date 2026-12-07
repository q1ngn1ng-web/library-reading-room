package com.example.service;

import com.example.exception.CustomException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 登录失败保护：计数、锁定、Redis 故障时的取舍、账号不存在时的哑比较。
 * Redis 打桩；口令比对用真实的 BCrypt。
 */
@ExtendWith(MockitoExtension.class)
class LoginAttemptServiceTest {

    private static final String FAIL_KEY = "auth:fail:user:alice";
    private static final String LOCK_KEY = "auth:lock:user:alice";

    @Mock
    private StringRedisTemplate redis;

    @Mock
    private ValueOperations<String, String> valueOps;

    @Spy
    private BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();

    @InjectMocks
    private LoginAttemptService service;

    private final String correctHash = new BCryptPasswordEncoder().encode("correct-pw");

    @BeforeEach
    void bindValueOps() {
        lenient().when(redis.opsForValue()).thenReturn(valueOps);
    }

    @Test
    void correctPasswordPassesAndClearsCounter() {
        when(redis.getExpire(LOCK_KEY)).thenReturn(-2L);
        service.check("user", "alice", "correct-pw", correctHash);
        verify(redis).delete(FAIL_KEY);
        verify(redis, never()).execute(any(RedisScript.class), anyList(), any());
    }

    @Test
    void wrongPasswordCountsOnce() {
        when(redis.getExpire(LOCK_KEY)).thenReturn(-2L);
        when(redis.execute(any(RedisScript.class), anyList(), any())).thenReturn(1L);
        CustomException e = assertThrows(CustomException.class,
                () -> service.check("user", "alice", "wrong-pw", correctHash));
        assertEquals("用户名或密码输入错误", e.getMsg());
        verify(redis).execute(any(RedisScript.class), eq(List.of(FAIL_KEY)), eq("600"));
        verify(valueOps, never()).set(anyString(), anyString(), any(Duration.class));
    }

    @Test
    @SuppressWarnings("unchecked")
    void fifthFailureLocksAccountAndResetsCounter() {
        when(redis.getExpire(LOCK_KEY)).thenReturn(-2L);
        when(redis.execute(any(RedisScript.class), anyList(), any())).thenReturn(1L, 2L, 3L, 4L, 5L);

        for (int i = 0; i < LoginAttemptService.MAX_FAILURES; i++) {
            assertThrows(CustomException.class, () -> service.check("user", "alice", "wrong-pw", correctHash));
        }

        verify(valueOps).set(LOCK_KEY, "1", Duration.ofMinutes(15));
        verify(redis).delete(FAIL_KEY);
    }

    @Test
    void sixthAttemptWithCorrectPasswordIsRejectedWhileLocked() {
        when(redis.getExpire(LOCK_KEY)).thenReturn(600L);
        CustomException e = assertThrows(CustomException.class,
                () -> service.check("user", "alice", "correct-pw", correctHash));
        assertTrue(e.getMsg().contains("锁定"), e.getMsg());
        assertTrue(e.getMsg().contains("10 分钟"), "要告诉用户还需等多久: " + e.getMsg());
        verify(encoder, never()).matches(any(), anyString()) ; // 被锁的账号不再消耗哈希运算
    }

    @Test
    void afterLockExpiryCorrectPasswordWorksAgain() {
        when(redis.getExpire(LOCK_KEY)).thenReturn(600L, -2L);
        assertThrows(CustomException.class, () -> service.check("user", "alice", "correct-pw", correctHash));
        service.check("user", "alice", "correct-pw", correctHash);
        verify(redis).delete(FAIL_KEY);
    }

    @Test
    void redisDown_isFailOpen() {
        when(redis.getExpire(LOCK_KEY)).thenThrow(new IllegalStateException("redis down"));
        assertDoesNotThrow(() -> service.check("user", "alice", "correct-pw", correctHash));
        // 计数写失败也不能影响登录结果
        doThrow(new IllegalStateException("redis down")).when(redis).execute(any(RedisScript.class), anyList(), any());
        CustomException e = assertThrows(CustomException.class,
                () -> service.check("user", "alice", "wrong-pw", correctHash));
        assertEquals("用户名或密码输入错误", e.getMsg());
    }

    @Test
    void unknownAccount_sameErrorMessageAndNoKeysCreated() {
        CustomException e = assertThrows(CustomException.class,
                () -> service.check("user", null, "whatever", null));
        assertEquals("用户名或密码输入错误", e.getMsg(), "与密码错误对外是同一句话");
        verify(redis, never()).execute(any(RedisScript.class), anyList(), any());
        verify(redis, never()).getExpire(anyString());
        verify(encoder).matches(eq("whatever"), anyString()); // 白算一次哈希，耗时与真实校验一致
    }

    @Test
    void keysAreCaseInsensitiveAndSeparatedByRole() {
        when(redis.getExpire("auth:lock:admin:alice")).thenReturn(-2L);
        when(redis.execute(any(RedisScript.class), anyList(), any())).thenReturn(1L);
        assertThrows(CustomException.class, () -> service.check("admin", "Alice", "wrong-pw", correctHash));
        verify(redis).execute(any(RedisScript.class), eq(List.of("auth:fail:admin:alice")), any());
    }

    @Test
    void hashLikePlaceholderIsNeverAccepted() {
        when(redis.getExpire(LOCK_KEY)).thenReturn(-2L);
        String placeholder = "$2a$10$DisabledNoLoginPlaceholder000000000000000000000000000000";
        assertThrows(CustomException.class, () -> service.check("user", "alice", placeholder, placeholder));
    }
}
