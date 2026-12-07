package com.example.dto;

import lombok.Data;
import lombok.ToString;

/**
 * 用户新建 / 资料更新的请求体。
 * 只声明"允许客户端提交"的字段，与实体分开：请求体里多出来的字段反序列化时直接丢弃，
 * 而 password 这类字段是否生效由服务端按场景决定，不再由"请求体里有没有"决定。
 */
@Data
public class UserSaveRequest {

    /** 为空表示新建 */
    private Integer id;

    /** 新建时必填；更新时只有管理员可以改 */
    private String username;

    /** 只在新建时生效。更新资料时忽略——改密走 /user/password，重置走管理端接口。不参与 toString */
    @ToString.Exclude
    private String password;

    private String nickname;
    private String sex;
    private Integer age;
    private String phone;
    private String role;
    private String avatar;
    private String email;
}
