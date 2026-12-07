package com.example.entity;

import lombok.Data;
import lombok.ToString;

import javax.persistence.*;

@Data
@Entity
@Table(name = "admin")
public class Admin {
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

    @Column(name = "role")
    private Integer role;

    @Column(name = "avatar")
    private String avatar;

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
