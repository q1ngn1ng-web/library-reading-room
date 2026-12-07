package com.example.entity;

import lombok.Data;
import lombok.ToString;

import javax.persistence.*;

@Data
@Entity
@Table(name = "user")
public class User {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    @Column(name = "username")
    private String username;
    /** 口令哈希。不参与 toString：实体被打进日志时不能把哈希带出去 */
    @ToString.Exclude
    @Column(name = "password")
    private String password;
    @Column(name = "nickname")
    private String nickname;
    @Column(name = "sex")
    private String sex;
    @Column(name = "age")
    private Integer age;
    @Column(name = "phone")
    private String phone;
    @Column(name = "chat")
    private Boolean chat;
    @Column(name = "role")
    private String role;
    @Column(name = "avatar")
    private String avatar;

    // 绑定邮箱（举报处理结果等通知渠道，可空）
    @Column(name = "email")
    private String email;
    @Transient
    @ToString.Exclude
    private String token;
    @Transient
    @ToString.Exclude
    private String verCode;
    @Transient
    @ToString.Exclude
    private String newPassword;

}
