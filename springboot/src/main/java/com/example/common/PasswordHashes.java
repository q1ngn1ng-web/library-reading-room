package com.example.common;

import org.springframework.security.crypto.password.PasswordEncoder;

import java.security.SecureRandom;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * 口令相关的纯函数：哈希格式判定、口令规则、口令校验、随机口令生成。
 * 登录、改密、启动迁移都从这里取判定，避免各写一份、各自走样。
 */
public final class PasswordHashes {

    public static final int MIN_LENGTH = 6;
    public static final int MAX_LENGTH = 20;

    /**
     * 完整的 BCrypt 格式：$2a / $2b / $2y 前缀、两位代价、53 个字符的盐与摘要，共 60 个字符。
     * 只判前缀（startsWith("$2a$")）会把损坏值当成哈希，也会把别的合法前缀当成明文再哈希一次。
     */
    private static final Pattern BCRYPT =
            Pattern.compile("^\\$2[aby]?\\$\\d{2}\\$[./A-Za-z0-9]{53}$");

    /** 12 位随机口令的字符表：去掉容易看混的 0/O、1/l/I，管理员口头转述时出错率低 */
    private static final String RANDOM_ALPHABET =
            "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghjkmnpqrstuvwxyz23456789";
    public static final int RANDOM_LENGTH = 12;

    private static final SecureRandom RANDOM = new SecureRandom();

    /** 账号不存在时用来"白算一次"的哈希，首次使用时生成 */
    private static volatile String dummyHash;

    private PasswordHashes() {
    }

    /** 库中值是否为格式完整的 BCrypt 哈希 */
    public static boolean isBcrypt(String stored) {
        return stored != null && BCRYPT.matcher(stored).matches();
    }

    /** 以 $2 开头却不是合法哈希：多半是损坏值或占位值，不能当明文比对，也不能再哈希一次 */
    public static boolean looksLikeHash(String stored) {
        return stored != null && stored.startsWith("$2");
    }

    /** 新口令规则：6 到 20 个字符，且不含空白字符 */
    public static boolean isValidPassword(String raw) {
        if (raw == null || raw.length() < MIN_LENGTH || raw.length() > MAX_LENGTH) {
            return false;
        }
        for (int i = 0; i < raw.length(); i++) {
            if (Character.isWhitespace(raw.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    public static String passwordRule() {
        return "密码长度需为 6 到 20 个字符，且不能包含空白字符";
    }

    /**
     * 口令校验。三种情况：
     * 合法哈希 → BCrypt 比对；像哈希但不合法 → 直接拒绝；
     * 其余 → 按存量明文比对（校验通过后由登录流程就地升级为哈希）。
     */
    public static boolean matches(String raw, String stored, PasswordEncoder encoder) {
        if (raw == null || stored == null || stored.isEmpty()) {
            return false;
        }
        if (isBcrypt(stored)) {
            return encoder.matches(raw, stored);
        }
        if (looksLikeHash(stored)) {
            return false;
        }
        return raw.equals(stored);
    }

    /**
     * 账号不存在时调用：做一次与真实校验同代价的哈希运算，
     * 让"账号不存在"与"密码错误"的响应耗时一致，外部无法靠计时枚举用户名。
     */
    public static boolean matchesDummy(String raw, PasswordEncoder encoder) {
        String hash = dummyHash;
        if (hash == null) {
            hash = encoder.encode("no-such-account:" + UUID.randomUUID());
            dummyHash = hash;
        }
        return encoder.matches(raw == null ? "" : raw, hash);
    }

    /** 生成 12 位随机口令（SecureRandom），明文只在调用处返回一次 */
    public static String randomPassword() {
        StringBuilder sb = new StringBuilder(RANDOM_LENGTH);
        for (int i = 0; i < RANDOM_LENGTH; i++) {
            sb.append(RANDOM_ALPHABET.charAt(RANDOM.nextInt(RANDOM_ALPHABET.length())));
        }
        return sb.toString();
    }
}
