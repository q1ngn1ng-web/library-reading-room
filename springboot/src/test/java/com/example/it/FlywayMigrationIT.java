package com.example.it;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationInfo;
import org.flywaydb.core.api.MigrationType;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Flyway 接入的两条路径都要验：
 * 空库 → 真的执行 V1、V2；已有数据的旧库 → 只打基线（不重放 V1），然后执行 V2，数据不动。
 *
 * 后一条是线上首次接入时真正会发生的事，演练清楚了才敢上线。
 */
@Tag("it")
class FlywayMigrationIT extends AbstractIntegrationTest {

    @Autowired
    private Flyway flyway;

    @Autowired
    private Environment environment;

    @Test
    void emptyDatabaseRunsEveryMigration() throws Exception {
        MigrationInfo[] applied = flyway.info().applied();
        assertEquals(2, applied.length, "V1 与 V2 都执行了");
        assertEquals("1", applied[0].getVersion().getVersion());
        assertEquals(MigrationType.SQL, applied[0].getType(), "空库要真的执行 V1 建表，而不是打基线跳过");
        assertEquals("2", applied[1].getVersion().getVersion());
        assertEquals(MigrationType.SQL, applied[1].getType());
        for (String table : List.of("chat_room", "user", "admin", "seat", "reservation",
                "chat_message", "feedback", "notice")) {
            assertTrue(tableExists(table), "迁移后缺少表: " + table);
        }
        assertTrue(columnExists("chat_message", "sender_role"), "V2 应给聊天消息加上发送者类型");
        assertTrue(columnIsNullable("chat_message", "user_id"), "V2 应把关联用户改为可空");
        assertTrue(columnIsNullable("feedback", "reporter_id"), "V2 应把举报人改为可空");
    }

    @Test
    void legacyDatabaseIsBaselinedAndV1IsNotReplayed() throws Exception {
        String itUrl = environment.getRequiredProperty("spring.datasource.url");
        String username = environment.getRequiredProperty("spring.datasource.username");
        String password = environment.getProperty("spring.datasource.password", "");
        String baselineUrl = SchemaResetInitializer.withBaselineDatabase(itUrl);
        String database = SchemaResetInitializer.databaseOf(baselineUrl);

        try (Connection connection = DriverManager.getConnection(SchemaResetInitializer.serverUrlOf(itUrl), username, password);
             Statement statement = connection.createStatement()) {
            statement.execute("DROP DATABASE IF EXISTS `" + database + "`");
            statement.execute("CREATE DATABASE `" + database + "` CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci");
        }

        // 1) 造一个"旧库"：表结构就是 V1 的样子，有数据，没有 Flyway 的历史表
        Flyway.configure().dataSource(baselineUrl, username, password)
                .locations("classpath:db/migration")
                .target("1") // 旧库只有 V1 的结构：之后的迁移正是要作用在它上面
                .baselineOnMigrate(false)
                .load()
                .migrate();
        try (Connection connection = DriverManager.getConnection(baselineUrl, username, password);
             Statement statement = connection.createStatement()) {
            statement.execute("DROP TABLE flyway_schema_history");
            statement.execute("INSERT INTO chat_room (floor, category, maxUser) VALUES (1, '旧库', 60)");
            statement.execute("INSERT INTO `user` (username, password, role, avatar) "
                    + "VALUES ('legacy', 'x', 'student', '/files/a.png')");
            // 助手占位账号（id=0）与两种需要纠正归属的消息
            statement.execute("SET SESSION sql_mode = CONCAT(@@sql_mode, ',NO_AUTO_VALUE_ON_ZERO')");
            statement.execute("INSERT INTO `user` (id, username, password, nickname, role, avatar) "
                    + "VALUES (0, '[assistant]', 'x', '[助手]', 'student', 'assistant.png')");
            statement.execute("INSERT INTO chat_message (room_id, user_id, name, content, type, is_anonymous, avatar) "
                    + "VALUES (1, 0, '[助手]', '3层没有空座', 'assistant', 0, 'assistant.png')");
            statement.execute("INSERT INTO chat_message (room_id, user_id, name, content, type, is_anonymous, avatar) "
                    + "VALUES (1, 1, '[管理员] 管理员2', '大家好', 'message', 0, 'a.png')");
        }

        // 2) 按线上的配置启动
        Flyway production = Flyway.configure().dataSource(baselineUrl, username, password)
                .locations("classpath:db/migration")
                .baselineOnMigrate(true)
                .baselineVersion("1")
                .load();
        production.migrate();

        MigrationInfo[] applied = production.info().applied();
        assertEquals(2, applied.length, "一条基线 + V2；V1 不能被重放: " + List.of(applied));
        assertEquals(MigrationType.BASELINE, applied[0].getType());
        assertEquals("1", applied[0].getVersion().getVersion());
        assertEquals(MigrationType.SQL, applied[1].getType());
        assertEquals("2", applied[1].getVersion().getVersion());

        // 3) 数据没丢，归属被纠正
        assertEquals(1, count(baselineUrl, username, password, "SELECT COUNT(*) FROM chat_room"));
        assertEquals(1, count(baselineUrl, username, password,
                "SELECT COUNT(*) FROM `user` WHERE username = 'legacy'"), "占位账号退役后，真实用户还在");
        assertEquals(0, count(baselineUrl, username, password,
                "SELECT COUNT(*) FROM `user` WHERE username = '[assistant]'"), "助手占位账号应被删除");
        assertEquals(2, count(baselineUrl, username, password, "SELECT COUNT(*) FROM chat_message"));
        assertEquals(2, count(baselineUrl, username, password,
                "SELECT COUNT(*) FROM chat_message WHERE sender_role IN ('ADMIN', 'ASSISTANT') AND user_id IS NULL"),
                "管理员与助手的消息：类型正确、不再关联用户");
        assertEquals(0, count(baselineUrl, username, password,
                "SELECT COUNT(*) FROM chat_message WHERE sender_role IS NULL OR sender_role = ''"),
                "不应有发送者类型为空的消息");

        // 4) 再启动一次：什么都不做
        assertEquals(0, production.migrate().migrationsExecuted, "已经是最新的，不应再执行任何迁移");
    }

    private boolean tableExists(String table) throws SQLException {
        try (Connection connection = dataSource.getConnection()) {
            DatabaseMetaData meta = connection.getMetaData();
            try (ResultSet rs = meta.getTables(connection.getCatalog(), null, table, null)) {
                return rs.next();
            }
        }
    }

    private boolean columnExists(String table, String column) throws SQLException {
        try (Connection connection = dataSource.getConnection()) {
            DatabaseMetaData meta = connection.getMetaData();
            try (ResultSet rs = meta.getColumns(connection.getCatalog(), null, table, column)) {
                return rs.next();
            }
        }
    }

    private boolean columnIsNullable(String table, String column) throws SQLException {
        try (Connection connection = dataSource.getConnection()) {
            DatabaseMetaData meta = connection.getMetaData();
            try (ResultSet rs = meta.getColumns(connection.getCatalog(), null, table, column)) {
                return rs.next() && "YES".equalsIgnoreCase(rs.getString("IS_NULLABLE"));
            }
        }
    }

    private static int count(String url, String username, String password, String sql) throws SQLException {
        try (Connection connection = DriverManager.getConnection(url, username, password);
             Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery(sql)) {
            rs.next();
            return rs.getInt(1);
        }
    }
}
