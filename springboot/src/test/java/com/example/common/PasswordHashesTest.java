package com.example.common;

import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import static org.junit.jupiter.api.Assertions.*;

/** 哈希格式判定、口令规则、口令校验、随机口令 */
class PasswordHashesTest {

    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();

    @Test
    void isBcrypt_acceptsAllValidPrefixes() {
        String rest = encoder.encode("123456").substring(4); // 去掉 "$2a$"，后面是代价与盐摘要
        assertTrue(PasswordHashes.isBcrypt("$2a$" + rest));
        assertTrue(PasswordHashes.isBcrypt("$2b$" + rest));
        assertTrue(PasswordHashes.isBcrypt("$2y$" + rest));
        assertFalse(PasswordHashes.isBcrypt(null));
        assertFalse(PasswordHashes.isBcrypt(""));
    }

    @Test
    void isBcrypt_rejectsPlaintextAndTruncatedValues() {
        assertFalse(PasswordHashes.isBcrypt("123456"), "明文不是哈希");
        String truncated = encoder.encode("123456").substring(0, 40);
        assertFalse(PasswordHashes.isBcrypt(truncated), "以 $2a$ 开头但长度不足 60 的值不是合法哈希");
        assertTrue(PasswordHashes.looksLikeHash(truncated), "但它也不该被当成明文");
        assertFalse(PasswordHashes.looksLikeHash("123456"));
    }

    @Test
    void matches_validHash() {
        String hash = encoder.encode("123456");
        assertTrue(PasswordHashes.matches("123456", hash, encoder));
        assertFalse(PasswordHashes.matches("wrong", hash, encoder));
        assertFalse(PasswordHashes.matches(null, hash, encoder));
        assertFalse(PasswordHashes.matches("123456", null, encoder));
    }

    @Test
    void matches_nonDefaultPrefixHashStillWorks() {
        // 其它工具生成的 $2b$ / $2y$ 哈希：原样可用，不会被误当明文
        String rest = encoder.encode("123456").substring(4);
        assertTrue(PasswordHashes.matches("123456", "$2b$" + rest, encoder));
        assertTrue(PasswordHashes.matches("123456", "$2y$" + rest, encoder));
    }

    @Test
    void matches_hashLikeButInvalidIsRejectedEvenWhenRawEqualsStored() {
        // 库里的占位串（以 $2 开头但不是合法哈希）：拿这串字面值来登录必须被拒，不能回退成明文比较
        String placeholder = "$2a$10$DisabledNoLoginPlaceholder000000000000000000000000000000";
        assertFalse(PasswordHashes.matches(placeholder, placeholder, encoder));
    }

    @Test
    void matches_legacyPlaintext() {
        assertTrue(PasswordHashes.matches("123456", "123456", encoder), "存量明文按明文比对，供登录时升级");
        assertFalse(PasswordHashes.matches("wrong", "123456", encoder));
    }

    @Test
    void matchesDummy_neverMatchesButRunsARealComparison() {
        assertFalse(PasswordHashes.matchesDummy("any-input", encoder));
        assertFalse(PasswordHashes.matchesDummy(null, encoder), "空输入也不能抛异常");
    }

    @Test
    void isValidPassword_rules() {
        assertTrue(PasswordHashes.isValidPassword("123456"));
        assertTrue(PasswordHashes.isValidPassword("a".repeat(20)));
        assertFalse(PasswordHashes.isValidPassword("12345"), "过短");
        assertFalse(PasswordHashes.isValidPassword("a".repeat(21)), "过长");
        assertFalse(PasswordHashes.isValidPassword("      "), "空白");
        assertFalse(PasswordHashes.isValidPassword("123 456"), "中间有空格");
        assertFalse(PasswordHashes.isValidPassword(null));
    }

    @Test
    void randomPassword_lengthAlphabetAndUniqueness() {
        String first = PasswordHashes.randomPassword();
        String second = PasswordHashes.randomPassword();
        assertEquals(12, first.length());
        assertNotEquals(first, second);
        for (char c : first.toCharArray()) {
            assertTrue(Character.isLetterOrDigit(c), "只含字母数字: " + c);
            assertFalse("0O1lI".indexOf(c) >= 0, "不含易混字符: " + c);
        }
        assertTrue(PasswordHashes.isValidPassword(first));
    }
}
