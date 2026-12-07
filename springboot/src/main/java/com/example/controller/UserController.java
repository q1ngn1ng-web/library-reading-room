package com.example.controller;

import cn.hutool.core.util.ObjectUtil;
import com.example.common.AuthContext;
import com.example.common.AuthPrincipal;
import com.example.common.JwtTokenUtils;
import com.example.common.Result;
import com.example.dto.UserSaveRequest;
import com.example.entity.User;
import com.example.entity.Params;
import com.example.service.UserService;
import com.github.pagehelper.PageInfo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.web.bind.annotation.*;
import com.example.common.AdminOnly;

import javax.annotation.Resource;
import javax.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Locale;

@CrossOrigin
@RestController
@RequestMapping("/user")
public class UserController {

    private static final Logger log = LoggerFactory.getLogger(UserController.class);

    @Resource
    private UserService userService;

    @Resource
    private StringRedisTemplate stringRedisTemplate;

    @PostMapping("/login")
    public Result login(@RequestBody User user, @RequestParam String key) {
        if (user == null || ObjectUtil.isEmpty(user.getVerCode())) {
            return Result.error("请输入验证码");
        }
        // 验证码从 Redis 读取（5 分钟 TTL）
        String cacheKey = "captcha:" + key;
        String value;
        try {
            value = stringRedisTemplate.opsForValue().get(cacheKey);
        } catch (Exception e) {
            log.error("验证码服务(Redis)不可用", e);
            return Result.error("验证码服务暂不可用，请稍后重试");
        }
        if (value == null) {
            return Result.error("验证码不正确或已过期");
        }
        // 一次性消费：校验之前就作废这张验证码。校验通过才删的话，同一张验证码在 5 分钟内
        // 可以反复用来试密码；现在猜错一次就得换一张，验证码才真正起到限速作用。
        stringRedisTemplate.delete(cacheKey);
        if (!value.equals(user.getVerCode().toLowerCase(Locale.ROOT))) {
            return Result.error("验证码不正确或已过期");
        }
        User loginUser = userService.login(user);
        return Result.success(loginUser);
    }

    /** 本人改密：复核原密码后写入新密码；此前签发的令牌随之失效 */
    @PostMapping("/password")
    public Result updatePassword(@RequestBody User body) {
        if (body == null || ObjectUtil.isNull(body.getPassword()) || body.getPassword().trim().isEmpty()) {
            return Result.error("原密码不能为空");
        }
        if (ObjectUtil.isNull(body.getNewPassword()) || body.getNewPassword().trim().isEmpty()) {
            return Result.error("新密码不能为空");
        }
        User currentUser = JwtTokenUtils.getCurrentUser();
        if (ObjectUtil.isNull(currentUser)) {
            return Result.error("用户获取不到，token验证失效，请重新登陆");
        }
        userService.changePassword(currentUser.getId(), body.getPassword(), body.getNewPassword());
        return Result.success();
    }

    /** 自助注册：用户名、密码必填；没有默认密码 */
    @PostMapping("/register")
    public Result register(@RequestBody UserSaveRequest req) {
        userService.register(req);
        return Result.success();
    }

    /**
     * 新建用户（id 为空，仅管理员）或更新资料（带 id）。
     * 请求体里能生效的字段由 UserSaveRequest 与服务层决定：密码只在新建时生效，角色与用户名只有管理员能改。
     */
    @PostMapping
    public Result save(@RequestBody UserSaveRequest req, HttpServletRequest request) {
        AuthPrincipal principal = AuthContext.current(request);
        if (principal == null) {
            return Result.error("未登录或会话已过期");
        }
        boolean admin = principal.isAdmin();
        if (req.getId() == null) {
            // 建号属管理操作
            if (!admin) {
                return Result.error("无权创建用户");
            }
            userService.create(req);
        } else {
            // 普通用户只能更新本人资料
            if (!admin && !req.getId().equals(principal.getId())) {
                return Result.error("只能修改自己的资料");
            }
            userService.updateProfile(req, admin);
        }
        return Result.success();
    }

    @AdminOnly
    @GetMapping
    public Result findAll() {
        List<User> list = userService.findAll();
        // 响应不回传密码哈希
        list.forEach(u -> u.setPassword(null));
        return Result.success(list);
    }

    @AdminOnly
    @GetMapping("/search")
    public Result findBySearch(Params params) {
        PageInfo<User> info = userService.findBySearch(params);
        info.getList().forEach(u -> u.setPassword(null));
        return Result.success(info);
    }

    @AdminOnly
    @DeleteMapping("/{id}")
    public Result delete(@PathVariable Integer id) {
        userService.delete(id);
        return Result.success();
    }

    /** 管理员重置密码：随机口令只在本次响应里返回一次 */
    @AdminOnly
    @PutMapping("/{id}/password")
    public Result resetPassword(@PathVariable Integer id) {
        String newPassword = userService.resetPassword(id);
        return Result.success(newPassword);
    }

    /** 绑定通知邮箱（服务端格式校验；更新后用户缓存失效由服务层处理） */
    @PutMapping("/email")
    public Result updateEmail(@RequestBody User body, HttpServletRequest request) {
        AuthPrincipal principal = AuthContext.currentUser(request);
        if (principal == null) {
            return Result.error("未登录或会话已过期");
        }
        userService.updateEmail(principal.getId(), body == null ? null : body.getEmail());
        return Result.success("邮箱绑定成功");
    }
}
