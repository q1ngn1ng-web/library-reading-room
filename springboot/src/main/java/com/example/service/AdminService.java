package com.example.service;

import cn.hutool.core.util.StrUtil;
import com.example.common.JwtTokenUtils;
import com.example.common.PasswordHashes;
import com.example.dao.AdminDao;
import com.example.dao.UserDao;
import com.example.dao.ChatRoomDao;
import com.example.dao.ReservationDao;
import com.example.dto.AdminProfileUpdateRequest;
import com.example.entity.Admin;
import com.example.exception.CustomException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import javax.annotation.Resource;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Service
public class AdminService {

    private static final int NICKNAME_MAX = 20;

    @Resource
    private AdminDao adminDao;

    @Resource
    private UserDao userDao;

    @Resource
    private ChatRoomDao chatRoomDao;

    @Resource
    private ReservationDao reservationDao;

    @Resource
    private BCryptPasswordEncoder passwordEncoder;

    @Resource
    private LoginAttemptService loginAttemptService;

    @Resource
    private AvatarFileService avatarFileService;

    @Resource
    private com.example.common.ws.RoomRegistry roomRegistry;

    /**
     * 管理员登录
     */
    public Admin login(Admin admin) {
        // 1. 进行一些非空判断
        if (admin == null || StrUtil.isBlank(admin.getUsername())) {
            throw new CustomException("用户名不能为空");
        }
        if (StrUtil.isBlank(admin.getPassword())) {
            throw new CustomException("密码不能为空");
        }
        // 2. 按用户名查询，密码本地校验。锁定检查、失败计数、口令比对都在 LoginAttemptService.check 里
        Admin loginAdmin = adminDao.findByName(admin.getUsername().trim());
        loginAttemptService.check("admin", loginAdmin == null ? null : loginAdmin.getUsername(),
                admin.getPassword(), loginAdmin == null ? null : loginAdmin.getPassword());
        // 3. 存量明文密码校验通过后就地升级为 BCrypt 哈希
        if (!PasswordHashes.isBcrypt(loginAdmin.getPassword())) {
            Admin upd = new Admin();
            upd.setId(loginAdmin.getId());
            upd.setPassword(passwordEncoder.encode(admin.getPassword()));
            adminDao.updateByPrimaryKeySelective(upd);
        }
        // 4. 生成token
        String token = JwtTokenUtils.genToken(loginAdmin.getId(), "admin");
        loginAdmin.setToken(token);
        loginAdmin.setPassword(null); // 响应不回传密码
        return loginAdmin;
    }

    /**
     * 本人改密：先复核原密码，再写入新密码，并让此前签发的所有令牌失效。
     */
    public void changePassword(Integer id, String oldPassword, String newPassword) {
        Admin existing = adminDao.selectByPrimaryKey(id);
        if (existing == null || !PasswordHashes.matches(oldPassword, existing.getPassword(), passwordEncoder)) {
            throw new CustomException("原密码输入错误");
        }
        if (!PasswordHashes.isValidPassword(newPassword)) {
            throw new CustomException(PasswordHashes.passwordRule());
        }
        Admin upd = new Admin();
        upd.setId(id);
        upd.setPassword(passwordEncoder.encode(newPassword));
        adminDao.updateByPrimaryKeySelective(upd);
        JwtTokenUtils.bumpPasswordVersion("admin", id);
        JwtTokenUtils.evictCache("admin:" + id);
    }

    /**
     * 查询所有管理员
     */
    public List<Admin> findAll() {
        return adminDao.selectAll();
    }

    /**
     * 根据ID查询管理员
     */
    public Admin findById(Integer id) {
        return adminDao.selectByPrimaryKey(id);
    }

    /**
     * 更新管理员本人的资料：只开昵称与头像两项。用户名、角色、密码都不在更新范围内——
     * 改密只能走 changePassword，其它入口一律不碰密码列。
     */
    public void updateProfile(Integer id, AdminProfileUpdateRequest req) {
        Admin existing = adminDao.selectByPrimaryKey(id);
        if (existing == null) {
            throw new CustomException("管理员不存在");
        }
        Admin upd = new Admin();
        upd.setId(id);
        if (req.getNickname() != null && req.getNickname().length() > NICKNAME_MAX) {
            throw new CustomException("昵称不能超过 " + NICKNAME_MAX + " 个字符");
        }
        upd.setNickname(req.getNickname());
        // 头像只接受本服务签发的地址（上传接口的返回值），其它写法一律忽略
        if (AvatarFileService.isManagedPath(req.getAvatar())) {
            upd.setAvatar(req.getAvatar());
        }
        adminDao.updateByPrimaryKeySelective(upd);
        JwtTokenUtils.evictCache("admin:" + id);
    }

    /**
     * 更换头像：只更新头像这一列。
     * 以前这里是把"查出来的整个管理员实体"再写回去，实体里带着密码哈希，
     * 写回时又被当成新密码哈希了一次——换个头像，密码就再也对不上了。
     */
    public String updateAvatar(Integer id, MultipartFile file) {
        String avatar = avatarFileService.store(file);
        Admin upd = new Admin();
        upd.setId(id);
        upd.setAvatar(avatar);
        adminDao.updateByPrimaryKeySelective(upd);
        JwtTokenUtils.evictCache("admin:" + id);
        return avatar;
    }

    /**
     * 删除管理员
     */
    public void delete(Integer id) {
        // 先查询是否存在该管理员
        Admin existAdmin = adminDao.selectByPrimaryKey(id);
        if (existAdmin == null) {
            throw new CustomException("管理员不存在");
        }
        // 执行删除
        adminDao.deleteByPrimaryKey(id);
        JwtTokenUtils.bumpPasswordVersion("admin", id);
        JwtTokenUtils.evictCache("admin:" + id);
    }

    /**
     * 获取仪表盘数据
     */
    public Map<String, Object> getDashboardData() {
        Map<String, Object> dashboardData = new HashMap<>();

        // 获取用户总数
        int userCount = userDao.findAll().size();
        dashboardData.put("userCount", userCount);

        // 在线用户数 = 各房间已登记的会话数之和（内存里的事实，不再读库里的计数列）
        int onlineUsers = roomRegistry.totalOnline();
        dashboardData.put("onlineUsers", onlineUsers);

        // 获取活跃聊天室数量
        int activeRooms = chatRoomDao.countActiveRooms();
        dashboardData.put("activeRooms", activeRooms);

        // 获取总预约数
        int totalReservations = reservationDao.countAll();
        dashboardData.put("totalReservations", totalReservations);

        // 获取当前活跃预约数
        int activeReservations = reservationDao.countActiveReservations();
        dashboardData.put("activeReservations", activeReservations);

        // 统计数据
        Map<String, Object> statistics = new HashMap<>();

        // 每日统计 - 最近7天
        List<Map<String, Object>> dailyStats = new ArrayList<>();
        LocalDate today = LocalDate.now();
        DateTimeFormatter formatter = DateTimeFormatter.ofPattern("yyyy-MM-dd");

        for (int i = 6; i >= 0; i--) {
            LocalDate date = today.minusDays(i);
            String dateStr = date.format(formatter);

            Map<String, Object> dayStat = new HashMap<>();
            dayStat.put("date", dateStr);
            dayStat.put("reservations", reservationDao.countByDate(dateStr));

            dailyStats.add(dayStat);
        }
        statistics.put("daily", dailyStats);

        // 每周统计 - 最近4周
        List<Map<String, Object>> weeklyStats = new ArrayList<>();
        // 实际项目中应添加周统计逻辑
        statistics.put("weekly", weeklyStats);

        // 每月统计 - 最近6个月
        List<Map<String, Object>> monthlyStats = new ArrayList<>();
        // 实际项目中应添加月统计逻辑
        statistics.put("monthly", monthlyStats);

        dashboardData.put("statistics", statistics);

        return dashboardData;
    }
}
