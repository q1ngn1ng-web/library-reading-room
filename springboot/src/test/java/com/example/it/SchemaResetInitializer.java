package com.example.it;

import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.Environment;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 集成测试启动前把测试库整个重建一遍，保证每次都从"空库 + 全部迁移"开始，结果可复现。
 *
 * 安全阀：只允许重建库名以 {@code _it} 结尾的库。配置写错指向了线上库时，这里直接拒绝启动，
 * 而不是把线上数据清掉。
 */
public class SchemaResetInitializer implements ApplicationContextInitializer<ConfigurableApplicationContext> {

    private static final Pattern DATABASE_IN_URL = Pattern.compile("jdbc:mysql://[^/]+/([^?]+)");

    @Override
    public void initialize(ConfigurableApplicationContext context) {
        Environment env = context.getEnvironment();
        String url = env.getRequiredProperty("spring.datasource.url");
        String username = env.getRequiredProperty("spring.datasource.username");
        String password = env.getProperty("spring.datasource.password", "");
        String database = databaseOf(url);
        if (database == null || !database.endsWith("_it")) {
            throw new IllegalStateException("集成测试只会重建库名以 _it 结尾的库，当前配置指向: " + database);
        }
        // 连接到服务器本身（不指定库），才能 DROP / CREATE 这个库
        String serverUrl = url.replace("/" + database, "/");
        try (Connection connection = DriverManager.getConnection(serverUrl, username, password);
             Statement statement = connection.createStatement()) {
            statement.execute("DROP DATABASE IF EXISTS `" + database + "`");
            statement.execute("CREATE DATABASE `" + database + "` CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci");
        } catch (SQLException e) {
            throw new IllegalStateException("重建集成测试库失败: " + e.getMessage(), e);
        }
    }

    static String databaseOf(String url) {
        Matcher matcher = DATABASE_IN_URL.matcher(url);
        return matcher.find() ? matcher.group(1) : null;
    }

    /** 同一个服务器上的"基线演练"库：库名加 _baseline 后缀 */
    static String withBaselineDatabase(String url) {
        String database = databaseOf(url);
        return url.replace("/" + database, "/" + database + "_baseline");
    }

    static String serverUrlOf(String url) {
        return url.replace("/" + databaseOf(url), "/");
    }
}
