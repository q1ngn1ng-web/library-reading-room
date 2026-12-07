package com.example.common;

/**
 * 当前操作者：身份类型 + 编号。
 *
 * 用户与管理员是两个独立的编号空间（用户表的自增 id 和管理员表的自增 id 会重合），
 * 所以身份必须由"类型 + 编号"共同表示。只放一个 id 的话，管理员在编号 3 时会被当成用户 3——
 * 聊天消息表的外键只指向用户表，管理员让助手代约就会以"用户 3"的名义下单。
 */
public final class AuthPrincipal {

    public enum Type {
        USER, ADMIN
    }

    private final Type type;
    private final Integer id;

    private AuthPrincipal(Type type, Integer id) {
        this.type = type;
        this.id = id;
    }

    /** @param role 令牌里的角色声明（user / admin） */
    public static AuthPrincipal of(String role, Integer id) {
        return new AuthPrincipal("admin".equals(role) ? Type.ADMIN : Type.USER, id);
    }

    public Type getType() {
        return type;
    }

    public Integer getId() {
        return id;
    }

    public boolean isUser() {
        return type == Type.USER;
    }

    public boolean isAdmin() {
        return type == Type.ADMIN;
    }

    /** 限流、缓存等需要按身份分键时用：两类身份的编号不会互相串 */
    public String key() {
        return type.name().toLowerCase() + ":" + id;
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof AuthPrincipal)) {
            return false;
        }
        AuthPrincipal that = (AuthPrincipal) other;
        return type == that.type && java.util.Objects.equals(id, that.id);
    }

    @Override
    public int hashCode() {
        return java.util.Objects.hash(type, id);
    }

    @Override
    public String toString() {
        return type + "#" + id;
    }
}
