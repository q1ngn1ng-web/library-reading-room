package com.example.controller;

import cn.hutool.core.util.ObjectUtil;
import com.example.common.JwtTokenUtils;
import com.example.common.Result;
import com.example.dto.AdminProfileUpdateRequest;
import com.example.entity.Admin;
import com.example.service.AdminService;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import javax.annotation.Resource;
import java.util.List;
import java.util.Map;

@CrossOrigin
@RestController
@RequestMapping("/admin")
public class AdminController {

    @Resource
    private AdminService adminService;

    /**
     * 管理员登录
     */
    @PostMapping("/login")
    public Result login(@RequestBody Admin admin) {
        Admin loginAdmin = adminService.login(admin);
        return Result.success(loginAdmin);
    }

    /** 本人改密：复核原密码后写入新密码；此前签发的令牌随之失效 */
    @PostMapping("/password")
    public Result updatePassword(@RequestBody Admin body) {
        if (body == null || body.getPassword() == null || body.getPassword().trim().isEmpty()) {
            return Result.error("原密码不能为空");
        }
        if (body.getNewPassword() == null || body.getNewPassword().trim().isEmpty()) {
            return Result.error("新密码不能为空");
        }
        Admin currentAdmin = JwtTokenUtils.getCurrentAdmin();
        if (currentAdmin == null) {
            return Result.error("token验证失效，请重新登陆");
        }
        adminService.changePassword(currentAdmin.getId(), body.getPassword(), body.getNewPassword());
        return Result.success();
    }

    /**
     * 获取仪表盘数据
     */
    @GetMapping("/dashboard")
    public Result getDashboardData() {
        Map<String, Object> dashboardData = adminService.getDashboardData();
        return Result.success(dashboardData);
    }

    /**
     * 获取所有管理员
     */
    @GetMapping("/findAll/{id}")
    public Result findAll() {
        List<Admin> list = adminService.findAll();
        // 响应不回传密码哈希
        list.forEach(a -> a.setPassword(null));
        return Result.success(list);
    }

    /**
     * 根据ID查询管理员
     */
    @GetMapping("/find/{id}")
    public Result findById(@PathVariable Integer id) {
        Admin admin = adminService.findById(id);
        if (admin != null) {
            admin.setPassword(null);
        }
        return Result.success(admin);
    }

    /**
     * 更新管理员本人的资料（昵称、头像）。只能改自己这条：路径里的 id 必须是当前登录的管理员
     */
    @PutMapping("/update/{id}")
    public Result update(@PathVariable Integer id, @RequestBody AdminProfileUpdateRequest req) {
        Admin currentAdmin = JwtTokenUtils.getCurrentAdmin();
        if (currentAdmin == null) {
            return Result.error("token验证失效，请重新登陆");
        }
        if (!currentAdmin.getId().equals(id)) {
            return Result.error("只能修改本人的资料");
        }
        adminService.updateProfile(id, req);
        return Result.success();
    }

    /**
     * 删除管理员
     */
    @DeleteMapping("delete/{id}")
    public Result delete(@PathVariable Integer id) {
        adminService.delete(id);
        return Result.success();
    }

    /**
     * 上传头像：只更新当前管理员的头像字段，返回相对路径 /files/{文件名}
     */
    @PostMapping("/avatar")
    public Result uploadAvatar(@RequestParam("file") MultipartFile file) {
        Admin currentAdmin = JwtTokenUtils.getCurrentAdmin();
        if (currentAdmin == null) {
            return Result.error("token验证失效，请重新登陆");
        }
        String avatarUrl = adminService.updateAvatar(currentAdmin.getId(), file);
        return Result.success(avatarUrl);
    }
}
