package com.example.service;

import cn.hutool.core.util.StrUtil;
import com.example.common.JwtTokenUtils;
import com.example.common.PasswordHashes;
import com.example.dao.FeedbackDao;
import com.example.dao.ReservationDao;
import com.example.dao.UserDao;
import com.example.dto.UserSaveRequest;
import com.example.entity.Params;
import com.example.entity.Reservation;
import com.example.entity.ReservationStatus;
import com.example.entity.User;
import com.example.exception.CustomException;
import com.github.pagehelper.PageHelper;
import com.github.pagehelper.PageInfo;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.annotation.Resource;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

@Service
public class UserService {

    /**
     * 角色取值。管理员建号与编辑时可选；自助注册只能选前两种，不能给自己贴管理员标签。
     * 库里统一存小写（前端注册页提交的是大写）。
     */
    private static final List<String> ROLES = List.of("student", "teacher", "admin");
    private static final List<String> SELF_REGISTER_ROLES = List.of("student", "teacher");

    private static final int USERNAME_MAX = 20;
    private static final int NICKNAME_MAX = 20;
    private static final int SEX_MAX = 20;
    private static final int EMAIL_MAX = 120;
    private static final int AGE_MIN = 1;
    private static final int AGE_MAX = 120;
    private static final Pattern PHONE = Pattern.compile("^1\\d{10}$");
    private static final Pattern EMAIL = Pattern.compile("^[\\w.+-]+@[\\w-]+(\\.[\\w-]+)+$");

    @Resource
    private UserDao userDao;

    @Resource
    private BCryptPasswordEncoder passwordEncoder;

    @Resource
    private LoginAttemptService loginAttemptService;

    @Resource
    private ReservationDao reservationDao;

    @Resource
    private FeedbackDao feedbackDao;

    @Resource
    private ReservationSettler settler;

    public List<User> findAll() {
        return userDao.selectAll();
    }

    public PageInfo<User> findBySearch(Params params) {
        // 开启分页查询
        int pageNum = params.getPageNum() == null ? 1 : params.getPageNum();
        int pageSize = params.getPageSize() == null ? 10 : params.getPageSize();
        PageHelper.startPage(pageNum, pageSize);
        // 接下来的查询会自动按照当前开启的分页设置来查询
        List<User> list = userDao.findBySearch(params);
        return PageInfo.of(list);
    }

    /** 自助注册：请求体只有这几个字段生效，没有默认口令 */
    public void register(UserSaveRequest req) {
        create(req, false);
    }

    /** 管理员建号 */
    public void create(UserSaveRequest req) {
        create(req, true);
    }

    private void create(UserSaveRequest req, boolean byAdmin) {
        String username = validUsername(req.getUsername());
        String rawPassword = req.getPassword();
        if (StrUtil.isBlank(rawPassword)) {
            throw new CustomException("请设置密码");
        }
        if (!PasswordHashes.isValidPassword(rawPassword)) {
            throw new CustomException(PasswordHashes.passwordRule());
        }
        // 同名账号不允许重复：按用户名查一次即可（用户名上有唯一索引兜底）
        if (userDao.findByName(username) != null) {
            throw new CustomException("该用户名已存在，请更换用户名");
        }
        User user = new User();
        user.setUsername(username);
        user.setPassword(passwordEncoder.encode(rawPassword));
        user.setRole(normalizeRole(req.getRole(), byAdmin ? ROLES : SELF_REGISTER_ROLES));
        user.setNickname(StrUtil.isBlank(req.getNickname()) ? username
                : validLength(req.getNickname(), NICKNAME_MAX, "昵称"));
        user.setSex(validLength(req.getSex(), SEX_MAX, "性别"));
        user.setAge(validAge(req.getAge()));
        user.setPhone(validPhone(req.getPhone()));
        user.setEmail(validEmail(req.getEmail()));
        user.setAvatar(AvatarFileService.isManagedPath(req.getAvatar())
                ? req.getAvatar() : AvatarFileService.DEFAULT_AVATAR);
        userDao.insertSelective(user);
    }

    /**
     * 更新资料。只写白名单里的列：昵称、性别、年龄、手机、头像、邮箱，管理员额外可改角色与用户名。
     * password 永远不在其中——改密只能走 changePassword（本人）或 resetPassword（管理员重置）。
     *
     * @param byAdmin 调用方是否为管理员；为 false 时请求体里的角色与用户名被忽略
     */
    public void updateProfile(UserSaveRequest req, boolean byAdmin) {
        if (userDao.selectByPrimaryKey(req.getId()) == null) {
            throw new CustomException("用户不存在");
        }
        User upd = new User();
        upd.setId(req.getId());
        upd.setNickname(validLength(req.getNickname(), NICKNAME_MAX, "昵称"));
        upd.setSex(validLength(req.getSex(), SEX_MAX, "性别"));
        upd.setAge(validAge(req.getAge()));
        upd.setPhone(validPhone(req.getPhone()));
        upd.setEmail(validEmail(req.getEmail()));
        // 头像只接受本服务签发的地址（上传接口的返回值），其它写法一律忽略
        if (AvatarFileService.isManagedPath(req.getAvatar())) {
            upd.setAvatar(req.getAvatar());
        }
        if (byAdmin) {
            if (StrUtil.isNotBlank(req.getRole())) {
                upd.setRole(normalizeRole(req.getRole(), ROLES));
            }
            if (StrUtil.isNotBlank(req.getUsername())) {
                String username = validUsername(req.getUsername());
                User sameName = userDao.findByName(username);
                if (sameName != null && !sameName.getId().equals(req.getId())) {
                    throw new CustomException("该用户名已存在，请更换用户名");
                }
                upd.setUsername(username);
            }
        }
        userDao.updateByPrimaryKeySelective(upd);
        // 写路径失效缓存
        JwtTokenUtils.evictCache("user:" + req.getId());
    }

    /**
     * 本人改密：先复核原密码，再写入新密码，并让此前签发的所有令牌失效。
     */
    public void changePassword(Integer id, String oldPassword, String newPassword) {
        User existing = userDao.selectByPrimaryKey(id);
        if (existing == null || !PasswordHashes.matches(oldPassword, existing.getPassword(), passwordEncoder)) {
            throw new CustomException("原密码输入错误");
        }
        writePassword(id, newPassword);
    }

    /**
     * 管理员重置密码：每次生成不同的 12 位随机口令，明文只出现在本次返回值里。
     */
    public String resetPassword(Integer id) {
        if (userDao.selectByPrimaryKey(id) == null) {
            throw new CustomException("用户不存在");
        }
        String newPassword = PasswordHashes.randomPassword();
        writePassword(id, newPassword);
        return newPassword;
    }

    private void writePassword(Integer id, String rawPassword) {
        if (!PasswordHashes.isValidPassword(rawPassword)) {
            throw new CustomException(PasswordHashes.passwordRule());
        }
        User upd = new User();
        upd.setId(id);
        upd.setPassword(passwordEncoder.encode(rawPassword));
        userDao.updateByPrimaryKeySelective(upd);
        // 口令变了：旧令牌全部作废，缓存里的旧资料也一并清掉
        JwtTokenUtils.bumpPasswordVersion("user", id);
        JwtTokenUtils.evictCache("user:" + id);
    }

    /**
     * 删除用户（硬删）。删除前必须先处理他的预约：
     * 预约表是级联删除的——用户一删，预约记录跟着没，座位却停在占用态，再也没有任何任务会回收它。
     */
    @Transactional
    public void delete(Integer id) {
        // 1) 结束全部活跃预约并释放座位
        for (Reservation reservation : reservationDao.findActiveByUserId(id)) {
            settler.settle(reservation, ReservationStatus.ADMIN_RELEASED, "账号被删除，预约已作废");
        }
        // 2) 他提交的举报保留，按匿名处理（举报人置空）
        feedbackDao.clearReporter(id);
        // 3) 删除用户（级联删除其预约记录与聊天记录）
        userDao.deleteByPrimaryKey(id);
        // 账号都没了，它名下的令牌不该继续有效
        JwtTokenUtils.bumpPasswordVersion("user", id);
        JwtTokenUtils.evictCache("user:" + id);
    }

    public User login(User user) {
        // 1. 进行一些非空判断
        if (user == null || StrUtil.isBlank(user.getUsername())) {
            throw new CustomException("用户名不能为空");
        }
        if (StrUtil.isBlank(user.getPassword())) {
            throw new CustomException("密码不能为空");
        }
        // 2. 按用户名查询，密码在本地校验（不再把明文密码拼进 SQL）。
        //    锁定检查、失败计数、口令比对都在 LoginAttemptService.check 里
        User loginUser = userDao.findByName(user.getUsername().trim());
        loginAttemptService.check("user", loginUser == null ? null : loginUser.getUsername(),
                user.getPassword(), loginUser == null ? null : loginUser.getPassword());
        // 3. 存量明文密码校验通过后就地升级为 BCrypt 哈希
        if (!PasswordHashes.isBcrypt(loginUser.getPassword())) {
            User upd = new User();
            upd.setId(loginUser.getId());
            upd.setPassword(passwordEncoder.encode(user.getPassword()));
            userDao.updateByPrimaryKeySelective(upd);
        }
        // 4. 生成token
        String token = JwtTokenUtils.genToken(loginUser.getId(), "user");
        loginUser.setToken(token);
        loginUser.setPassword(null); // 响应不回传密码
        return loginUser;
    }

    public User findById(Integer id) {
        return userDao.selectByPrimaryKey(id);
    }

    /** 绑定通知邮箱：必须是一个格式正确的邮箱 */
    public void updateEmail(Integer userId, String email) {
        String value = validEmail(email);
        if (StrUtil.isBlank(value)) {
            throw new CustomException("邮箱格式不正确");
        }
        User upd = new User();
        upd.setId(userId);
        upd.setEmail(value);
        userDao.updateByPrimaryKeySelective(upd);
        JwtTokenUtils.evictCache("user:" + userId);
    }

    private static String validUsername(String username) {
        String value = username == null ? "" : username.trim();
        if (value.isEmpty()) {
            throw new CustomException("用户名不能为空");
        }
        if (value.length() > USERNAME_MAX || containsWhitespace(value)) {
            throw new CustomException("用户名不能超过 " + USERNAME_MAX + " 个字符，且不能包含空白字符");
        }
        return value;
    }

    private static String normalizeRole(String role, List<String> allowed) {
        if (StrUtil.isBlank(role)) {
            return "student";
        }
        String value = role.trim().toLowerCase(Locale.ROOT);
        if (!allowed.contains(value)) {
            throw new CustomException("角色取值不合法");
        }
        return value;
    }

    /** 空值原样返回（null 表示不更新），非空时不能超过列宽 */
    private static String validLength(String value, int max, String label) {
        if (value != null && value.length() > max) {
            throw new CustomException(label + "不能超过 " + max + " 个字符");
        }
        return value;
    }

    private static Integer validAge(Integer age) {
        if (age != null && (age < AGE_MIN || age > AGE_MAX)) {
            throw new CustomException("年龄应在 " + AGE_MIN + " 到 " + AGE_MAX + " 之间");
        }
        return age;
    }

    /** 手机号格式校验（非空时）：11 位、以 1 开头 */
    private static String validPhone(String phone) {
        if (StrUtil.isBlank(phone)) {
            return phone;
        }
        String value = phone.trim();
        if (!PHONE.matcher(value).matches()) {
            throw new CustomException("手机号应为 11 位数字");
        }
        return value;
    }

    private static String validEmail(String email) {
        if (StrUtil.isBlank(email)) {
            return email;
        }
        String value = email.trim();
        if (value.length() > EMAIL_MAX || !EMAIL.matcher(value).matches()) {
            throw new CustomException("邮箱格式不正确");
        }
        return value;
    }

    private static boolean containsWhitespace(String value) {
        for (int i = 0; i < value.length(); i++) {
            if (Character.isWhitespace(value.charAt(i))) {
                return true;
            }
        }
        return false;
    }
}
