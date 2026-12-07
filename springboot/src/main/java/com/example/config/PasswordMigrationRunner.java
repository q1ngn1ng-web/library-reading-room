package com.example.config;

import com.example.common.PasswordHashes;
import com.example.dao.AdminDao;
import com.example.dao.UserDao;
import com.example.entity.Admin;
import com.example.entity.User;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Component;

import javax.annotation.Resource;
import java.util.List;

/**
 * 启动迁移器：把库中所有"不是 BCrypt 哈希"的存量明文密码就地哈希化。
 * 保证服务启动后数据库里的密码字段一定全部为哈希，不依赖任何用户登录触发。
 *
 * "是不是哈希"按完整格式判定（见 PasswordHashes.isBcrypt）。以 $2 开头却格式不对的值
 * 既不是明文也不是可用哈希——多半是损坏或占位数据，原样保留并告警，不拿来再哈希一次：
 * 那样等于把一串库里的值变成了可以登录的密码。
 */
@Component
public class PasswordMigrationRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(PasswordMigrationRunner.class);

    @Resource
    private UserDao userDao;

    @Resource
    private AdminDao adminDao;

    @Resource
    private BCryptPasswordEncoder passwordEncoder;

    @Override
    public void run(ApplicationArguments args) {
        int migrated = 0;
        int skipped = 0;

        List<User> users = userDao.selectAll();
        for (User u : users) {
            if (PasswordHashes.looksLikeHash(u.getPassword()) && !PasswordHashes.isBcrypt(u.getPassword())) {
                skipped++;
                log.warn("用户 {} 的口令字段不是合法的 BCrypt 哈希，未做迁移；该账号无法登录，需要重置口令", u.getUsername());
            } else if (needsHash(u.getPassword())) {
                User upd = new User();
                upd.setId(u.getId());
                upd.setPassword(passwordEncoder.encode(u.getPassword()));
                userDao.updateByPrimaryKeySelective(upd);
                migrated++;
            }
        }

        List<Admin> admins = adminDao.selectAll();
        for (Admin a : admins) {
            if (PasswordHashes.looksLikeHash(a.getPassword()) && !PasswordHashes.isBcrypt(a.getPassword())) {
                skipped++;
                log.warn("管理员 {} 的口令字段不是合法的 BCrypt 哈希，未做迁移；该账号无法登录，需要重置口令", a.getUsername());
            } else if (needsHash(a.getPassword())) {
                Admin upd = new Admin();
                upd.setId(a.getId());
                upd.setPassword(passwordEncoder.encode(a.getPassword()));
                adminDao.updateByPrimaryKeySelective(upd);
                migrated++;
            }
        }

        log.info("密码哈希迁移检查完成：本次升级 {} 条明文密码，跳过 {} 条格式异常的值", migrated, skipped);
    }

    /** 需要哈希的只有明文：非空、不是合法哈希、也不像哈希 */
    private boolean needsHash(String stored) {
        return stored != null && !stored.isEmpty()
                && !PasswordHashes.isBcrypt(stored) && !PasswordHashes.looksLikeHash(stored);
    }
}
