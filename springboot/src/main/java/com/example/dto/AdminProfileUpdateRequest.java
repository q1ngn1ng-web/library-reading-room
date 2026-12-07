package com.example.dto;

import lombok.Data;

/** 管理员本人资料的更新请求体：只开昵称与头像两项，用户名、角色、密码都不在里面 */
@Data
public class AdminProfileUpdateRequest {

    private String nickname;
    private String avatar;
}
