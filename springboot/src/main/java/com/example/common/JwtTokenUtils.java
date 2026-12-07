package com.example.common;

import cn.hutool.core.date.DateUtil;
import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONUtil;
import com.auth0.jwt.JWT;
import com.auth0.jwt.JWTVerifier;
import com.auth0.jwt.algorithms.Algorithm;
import com.auth0.jwt.exceptions.JWTVerificationException;
import com.auth0.jwt.interfaces.DecodedJWT;
import com.example.entity.Admin;
import com.example.entity.User;
import com.example.service.AdminService;
import com.example.service.UserService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import javax.annotation.PostConstruct;
import javax.annotation.Resource;
import javax.servlet.http.HttpServletRequest;
import java.util.Date;
import java.util.concurrent.TimeUnit;

/**
 * JWT 工具：统一使用服务端独立密钥签发与验签（密钥经环境变量 JWT_SECRET 注入），
 * payload 携带 userId（audience）、role（claim：user/admin）与 pwdv（签发时的口令版本号）。
 * REST 拦截器与 WebSocket 握手共用 verifyToken，身份以 token 为准。
 *
 * 令牌本身是无状态的：签出去之后在过期前一直有效。改了密码也没法让已经发出去的令牌作废。
 * 所以每次签发时记下"当时的口令版本"，验签时再和库里的当前版本比一次：改密或重置时把版本加一，
 * 旧令牌记录的版本就对不上了，等于被吊销。
 */
@Component
public class JwtTokenUtils {

    private static final Logger log = LoggerFactory.getLogger(JwtTokenUtils.class);

    /** 口令版本声明名 */
    private static final String CLAIM_PASSWORD_VERSION = "pwdv";

    private static UserService staticUserService;
    private static AdminService staticAdminService;
    private static StringRedisTemplate staticRedis;
    private static String SECRET;
    private static int EXPIRE_HOURS;

    @Resource
    private UserService userService;

    @Resource
    private AdminService adminService;

    @Resource
    private StringRedisTemplate stringRedisTemplate;

    @Value("${jwt.secret:}")
    private String secret;

    @Value("${jwt.expire-hours:4}")
    private int expireHours;

    @PostConstruct
    public void init() {
        if (StrUtil.isBlank(secret)) {
            // fail-fast：密钥未配置直接拒绝启动，避免生产环境裸奔默认密钥
            throw new IllegalStateException("JWT_SECRET 未配置：请通过环境变量注入强随机密钥");
        }
        SECRET = secret;
        EXPIRE_HOURS = expireHours;
        staticUserService = userService;
        staticAdminService = adminService;
        staticRedis = stringRedisTemplate;
    }

    /**
     * 生成 token：audience 存 userId，claim 存角色与当前口令版本
     */
    public static String genToken(Integer userId, String role) {
        return JWT.create()
                .withAudience(userId.toString())
                .withClaim("role", role)
                .withClaim(CLAIM_PASSWORD_VERSION, versionOrZero(currentPasswordVersion(role, userId)))
                .withExpiresAt(DateUtil.offsetHour(new Date(), EXPIRE_HOURS))
                .sign(Algorithm.HMAC256(SECRET));
    }

    /**
     * 验签并解析 token，同时确认签发之后口令没有被改过。
     * 验签失败抛出 JWTVerificationException；口令已变更同样抛 JWTVerificationException（子类 TokenRevokedException）。
     */
    public static DecodedJWT verifyToken(String token) {
        JWTVerifier verifier = JWT.require(Algorithm.HMAC256(SECRET)).build();
        DecodedJWT jwt = verifier.verify(token);
        Integer tokenVersion = jwt.getClaim(CLAIM_PASSWORD_VERSION).asInt();
        Integer currentVersion = currentPasswordVersion(getTokenRole(jwt), getTokenUserId(jwt));
        if (currentVersion != null && currentVersion.intValue() != versionOrZero(tokenVersion)) {
            throw new TokenRevokedException("口令已变更，请重新登录");
        }
        return jwt;
    }

    /**
     * 口令被修改、重置或账号被删除时调用：版本加一，该账号此前签发的所有令牌随即失效。
     * Redis 不可用时递增会丢失，那些旧令牌在过期前（最长 4 小时）仍然有效——记 ERROR 以便排查。
     */
    public static void bumpPasswordVersion(String role, Integer id) {
        if (staticRedis == null) {
            return;
        }
        try {
            staticRedis.opsForValue().increment(passwordVersionKey(role, id));
        } catch (Exception e) {
            log.error("口令版本递增失败（Redis 不可用）：{} {} 的旧令牌在 Redis 恢复前仍可能有效: {}",
                    role, id, e.getMessage());
        }
    }

    /**
     * 账号当前的口令版本，没有记录视为 0。
     * Redis 不可用时返回 null：调用方据此跳过版本比对（放行），不因为缓存故障把所有人踢下线。
     */
    static Integer currentPasswordVersion(String role, Integer id) {
        if (staticRedis == null) {
            return null;
        }
        try {
            String value = staticRedis.opsForValue().get(passwordVersionKey(role, id));
            return value == null ? 0 : Integer.parseInt(value);
        } catch (Exception e) {
            log.warn("读取口令版本失败（Redis 不可用），跳过令牌吊销检查: {} {}: {}", role, id, e.getMessage());
            return null;
        }
    }

    private static int versionOrZero(Integer version) {
        return version == null ? 0 : version;
    }

    private static String passwordVersionKey(String role, Integer id) {
        return "auth:pwdv:" + role + ":" + id;
    }

    public static Integer getTokenUserId(DecodedJWT jwt) {
        return Integer.valueOf(jwt.getAudience().get(0));
    }

    public static String getTokenRole(DecodedJWT jwt) {
        String role = jwt.getClaim("role").asString();
        return StrUtil.isBlank(role) ? "user" : role;
    }

    /**
     * 获取当前登录用户（userId/role 由 JwtInterceptor 验签后注入请求上下文）。
     * 用户信息走 Redis 缓存（TTL 30min，写路径主动失效），未命中回查数据库。
     */
    public static User getCurrentUser() {
        AuthPrincipal principal = AuthContext.current(currentRequest());
        if (principal == null || !principal.isUser()) {
            return null;
        }
        Integer userId = principal.getId();
        try {
            return getCached("user:" + userId, User.class, () -> staticUserService.findById(userId));
        } catch (Exception e) {
            log.error("获取当前登录用户失败, userId={}", userId, e);
            return null;
        }
    }

    public static Admin getCurrentAdmin() {
        AuthPrincipal principal = AuthContext.current(currentRequest());
        if (principal == null || !principal.isAdmin()) {
            return null;
        }
        Integer userId = principal.getId();
        try {
            return getCached("admin:" + userId, Admin.class, () -> staticAdminService.findById(userId));
        } catch (Exception e) {
            log.error("获取当前登录管理员失败, adminId={}", userId, e);
            return null;
        }
    }

    /**
     * 通用读缓存：Redis 异常时降级直查数据库，不拖垮主流程
     */
    private static <T> T getCached(String key, Class<T> clazz, java.util.function.Supplier<T> dbLoader) {
        try {
            String cached = staticRedis == null ? null : staticRedis.opsForValue().get(key);
            if (cached != null) {
                return JSONUtil.toBean(cached, clazz);
            }
        } catch (Exception e) {
            log.warn("Redis 不可用，缓存降级直查DB: key={}", key, e);
        }
        T value = dbLoader.get();
        if (value != null && staticRedis != null) {
            try {
                staticRedis.opsForValue().set(key, JSONUtil.toJsonStr(value), 30, TimeUnit.MINUTES);
            } catch (Exception ignore) {
                // 缓存写失败不影响主流程
            }
        }
        return value;
    }

    /**
     * 写路径失效缓存（更新资料/改密/删除/重置密码后调用）
     */
    public static void evictCache(String key) {
        if (staticRedis == null) {
            return;
        }
        try {
            staticRedis.delete(key);
        } catch (Exception e) {
            log.warn("缓存失效操作失败: key={}", key, e);
        }
    }

    private static HttpServletRequest currentRequest() {
        try {
            return ((ServletRequestAttributes) RequestContextHolder.getRequestAttributes()).getRequest();
        } catch (Exception e) {
            return null;
        }
    }
}
