package com.example.tools;

import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import java.security.SecureRandom;
import java.util.List;

/**
 * 演示数据写入工具（只给开发环境用，生产不执行）。
 *
 * 用途：空库启动后，库里只有表结构、没有账号和座位，什么都做不了。这个工具写入最小可用的演示数据：
 * 1 个管理员 + 2 个用户（口令随机生成，只在本次运行里打印一次）、11 个楼层聊天室、3 个楼层的座位、1 条公告。
 *
 * 为什么不用 SQL 脚本：口令必须是 BCrypt 哈希，而哈希要由程序生成；SQL 文件里只能写死哈希，
 * 写死就等于公开了口令。
 *
 * 为什么不用 Flyway：演示数据会变（加个账号、改个楼层），而迁移是"只增不改、执行一次"的，
 * 混在一起迟早对不上。
 *
 * 运行（开发环境）：
 * <pre>
 *   cd springboot
 *   DB_USERNAME=root DB_PASSWORD=你的密码 mvn -q spring-boot:run -Dapp.main-class=com.example.tools.SeedDemoData
 * </pre>
 * 库里已经有账号时直接拒绝执行；确实要强行写入，加 --force。
 */
// 注意：这里故意不用 @SpringBootApplication / @Configuration / @Component。
// 工具类在 com.example.tools 包下，会被应用本体的组件扫描扫到；一旦被当成组件，
// 线上进程里就多出一个"往库里写演示数据"的 CommandLineRunner，还可能和同名 Bean 冲突导致启动失败。
// 只在 main 里显式把它注册进一个独立的上下文。
@EnableAutoConfiguration
public class SeedDemoData implements CommandLineRunner {

    private static final String DEFAULT_AVATAR = "/files/default-avatar.png";
    /** 与 PasswordHashes 的随机口令规则一致：去掉容易看混的 0 O 1 l I */
    private static final String ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghjkmnpqrstuvwxyz23456789";
    private static final int PASSWORD_LENGTH = 12;

    private static final List<String[]> ROOMS = List.of(
            new String[]{"1", "计算机科学"}, new String[]{"2", "文学艺术"}, new String[]{"3", "工程技术"},
            new String[]{"4", "数学"}, new String[]{"5", "物理"}, new String[]{"6", "化学"},
            new String[]{"7", "生物"}, new String[]{"8", "历史"}, new String[]{"9", "地理"},
            new String[]{"10", "经济"}, new String[]{"11", "其他"});
    /** 演示座位只放 3 个楼层：每层 4 排 × 10 个 */
    private static final int SEAT_FLOORS = 3;
    private static final int SEATS_PER_FLOOR = 40;
    private static final int ROW_WIDTH = 10;

    private final JdbcTemplate jdbc;
    /** 直接 new，不注册成 Bean：避免和项目里的 passwordEncoder 撞名 */
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();

    public SeedDemoData(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public static void main(String[] args) {
        SpringApplication application = new SpringApplication(SeedDemoData.class);
        application.setWebApplicationType(WebApplicationType.NONE);
        application.run(args);
    }

    @Override
    public void run(String... args) {
        boolean force = List.of(args).contains("--force");
        Integer users = jdbc.queryForObject("SELECT COUNT(*) FROM `user`", Integer.class);
        Integer admins = jdbc.queryForObject("SELECT COUNT(*) FROM admin", Integer.class);
        if (!force && (users != null && users > 0 || admins != null && admins > 0)) {
            System.out.println("[演示数据] 库里已经有账号（用户 " + users + " 个、管理员 " + admins
                    + " 个），不重复写入。确实要强行写入请加 --force");
            return;
        }

        String adminPassword = randomPassword();
        jdbc.update("INSERT INTO admin (username, password, nickname, role, avatar) VALUES (?, ?, ?, ?, ?)",
                "admin", encoder.encode(adminPassword), "演示管理员", 1, DEFAULT_AVATAR);

        String[][] demoUsers = {{"20230001", "演示用户甲"}, {"20230002", "演示用户乙"}};
        String[] userPasswords = new String[demoUsers.length];
        for (int i = 0; i < demoUsers.length; i++) {
            userPasswords[i] = randomPassword();
            jdbc.update("INSERT INTO `user` (username, password, nickname, role, avatar) VALUES (?, ?, ?, ?, ?)",
                    demoUsers[i][0], encoder.encode(userPasswords[i]), demoUsers[i][1], "student", DEFAULT_AVATAR);
        }

        for (String[] room : ROOMS) {
            jdbc.update("INSERT INTO chat_room (floor, category, is_available, is_chat, maxUser, currentUser, row_width) "
                            + "VALUES (?, ?, 1, 1, 60, 0, ?)",
                    Integer.parseInt(room[0]), room[1], ROW_WIDTH);
        }
        for (int floor = 1; floor <= SEAT_FLOORS; floor++) {
            for (int number = 1; number <= SEATS_PER_FLOOR; number++) {
                jdbc.update("INSERT INTO seat (room_id, number, status, features) VALUES (?, ?, 0, ?)",
                        floor, number, featuresOf(number));
            }
        }
        jdbc.update("INSERT INTO notice (name, content, time) VALUES (?, ?, ?)",
                "欢迎使用", "这是演示数据：座位可以预约，聊天室凭有效预约进入。", "2026-01-01 09:00:00");

        System.out.println();
        System.out.println("[演示数据] 写入完成。以下口令只打印这一次，请自行保存：");
        System.out.println("  管理员  admin       " + adminPassword);
        for (int i = 0; i < demoUsers.length; i++) {
            System.out.printf("  用户    %-11s %s%n", demoUsers[i][0], userPasswords[i]);
        }
        System.out.println("[演示数据] 楼层聊天室 " + ROOMS.size() + " 个，座位 " + (SEAT_FLOORS * SEATS_PER_FLOOR)
                + " 个（1–" + SEAT_FLOORS + " 楼），公告 1 条");
    }

    /** 座位属性沿用线上的预标规则：尾号 0/9 靠窗，尾号 3/8 电源位 */
    private static String featuresOf(int number) {
        StringBuilder features = new StringBuilder();
        int tail = number % 10;
        if (tail == 0 || tail == 9) {
            features.append("WINDOW");
        }
        if (tail == 3 || tail == 8) {
            if (features.length() > 0) {
                features.append(',');
            }
            features.append("POWER");
        }
        return features.length() == 0 ? null : features.toString();
    }

    private static String randomPassword() {
        SecureRandom random = new SecureRandom();
        StringBuilder password = new StringBuilder(PASSWORD_LENGTH);
        for (int i = 0; i < PASSWORD_LENGTH; i++) {
            password.append(ALPHABET.charAt(random.nextInt(ALPHABET.length())));
        }
        return password.toString();
    }
}
