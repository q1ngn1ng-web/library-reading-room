package com.example.service;

import com.example.common.PasswordHashes;
import com.example.exception.CustomException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;

import javax.annotation.Resource;
import java.time.Duration;
import java.util.Collections;
import java.util.Locale;

/**
 * 登录失败保护：失败计数、账号锁定，以及"口令是否正确"的统一判定。
 * 用户端与管理端共用；登录流程在查库之后调用一次 check，计数与锁定都由这里处理。
 *
 * Redis 不可用时的取舍：按"未锁定"放行并打 WARN。登录本来就依赖 Redis（验证码），
 * 因为它故障就把所有人挡在门外，代价比放弃一段时间的防暴力破解更大。
 */
@Service
public class LoginAttemptService {

    private static final Logger log = LoggerFactory.getLogger(LoginAttemptService.class);

    /** 10 分钟内失败达到这个次数就锁定 */
    public static final int MAX_FAILURES = 5;
    private static final Duration FAILURE_WINDOW = Duration.ofMinutes(10);
    private static final Duration LOCK_DURATION = Duration.ofMinutes(15);

    /** 计数加一，并在第一次失败时设置过期时间。两步必须一起生效，所以放进同一个脚本（Redis 执行脚本时不会被打断） */
    private static final RedisScript<Long> COUNT_FAILURE = RedisScript.of(
            "local c = redis.call('INCR', KEYS[1]) "
                    + "if c == 1 then redis.call('EXPIRE', KEYS[1], ARGV[1]) end "
                    + "return c",
            Long.class);

    @Resource
    private StringRedisTemplate stringRedisTemplate;

    @Resource
    private BCryptPasswordEncoder passwordEncoder;

    /**
     * 校验口令，失败时计数，达到阈值后锁定。
     *
     * @param role       user / admin
     * @param username   库中该账号的规范用户名；账号不存在时传 null（此时仍做一次同代价的哑比较）
     * @param rawPassword 用户提交的口令明文
     * @param storedHash  库中的口令哈希；账号不存在时传 null
     * @throws CustomException 账号被锁定，或用户名/密码错误（两种失败对外是同一句话）
     */
    public void check(String role, String username, String rawPassword, String storedHash) {
        if (username != null) {
            long locked = lockedSeconds(role, username);
            if (locked > 0) {
                throw new CustomException("该账号登录失败次数过多，已锁定 " + minutesLeft(locked) + " 分钟，请稍后再试");
            }
        }
        boolean matched = username != null
                ? PasswordHashes.matches(rawPassword, storedHash, passwordEncoder)
                : PasswordHashes.matchesDummy(rawPassword, passwordEncoder);
        if (!matched) {
            if (username != null) {
                recordFailure(role, username);
            }
            throw new CustomException("用户名或密码输入错误");
        }
        if (username != null) {
            recordSuccess(role, username);
        }
    }

    /** 账号剩余锁定秒数，未锁定返回 0 */
    long lockedSeconds(String role, String username) {
        try {
            Long ttl = stringRedisTemplate.getExpire(lockKey(role, username));
            return ttl == null || ttl < 0 ? 0 : ttl;
        } catch (Exception e) {
            log.warn("登录锁定检查失败（Redis 不可用），按未锁定处理: {}", e.getMessage());
            return 0;
        }
    }

    void recordFailure(String role, String username) {
        try {
            String failKey = failKey(role, username);
            Long count = stringRedisTemplate.execute(
                    COUNT_FAILURE, Collections.singletonList(failKey),
                    String.valueOf(FAILURE_WINDOW.getSeconds()));
            if (count != null && count >= MAX_FAILURES) {
                stringRedisTemplate.opsForValue().set(lockKey(role, username), "1", LOCK_DURATION);
                // 锁定后计数清零：锁定期满是从头计数，而不是"再错一次立刻再锁"
                stringRedisTemplate.delete(failKey);
            }
        } catch (Exception e) {
            log.warn("登录失败计数失败（Redis 不可用），本次不计: {}", e.getMessage());
        }
    }

    void recordSuccess(String role, String username) {
        try {
            stringRedisTemplate.delete(failKey(role, username));
        } catch (Exception e) {
            log.warn("清除登录失败计数失败（Redis 不可用）: {}", e.getMessage());
        }
    }

    private static String minutesLeft(long seconds) {
        return String.valueOf((seconds + 59) / 60);
    }

    private static String failKey(String role, String username) {
        return "auth:fail:" + role + ":" + username.toLowerCase(Locale.ROOT);
    }

    private static String lockKey(String role, String username) {
        return "auth:lock:" + role + ":" + username.toLowerCase(Locale.ROOT);
    }
}
