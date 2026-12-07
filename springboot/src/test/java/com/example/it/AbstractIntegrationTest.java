package com.example.it;

import org.junit.jupiter.api.Tag;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 集成测试的基类：起一个完整的 Spring 上下文（配置、Mapper、迁移都与线上一致），连真实的 MySQL。
 *
 * 测试之间互相不依赖：每个用例自己造一个房间/用户/座位……用完不清理，
 * 因为下一种子的库在启动时已经整个重建过。
 */
@Tag("it")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ContextConfiguration(initializers = SchemaResetInitializer.class)
@ActiveProfiles("it")
abstract class AbstractIntegrationTest {

    /** 远期时间：定时任务（超时释放、到期结算）不会把测试数据改掉 */
    protected static final String FUTURE = "2099-01-01 00:00:00";
    /** TIMESTAMP 类型的上限是 2038 年 */
    protected static final String FUTURE_TIMESTAMP = "2037-12-31 23:59:59";
    protected static final String PAST = "2020-01-01 00:00:00";

    @Autowired
    protected DataSource dataSource;

    /** 刚插入的一行：自增主键 + 每一列实际写入的值 */
    protected static final class Row {
        private final int id;
        private final Map<String, Object> values;

        Row(int id, Map<String, Object> values) {
            this.id = id;
            this.values = values;
        }

        int id() {
            return id;
        }

        int num(String column) {
            return ((Number) values.get(column)).intValue();
        }

        String text(String column) {
            return (String) values.get(column);
        }
    }

    /**
     * 往表里插一行"所有列都非空"的数据。
     * 每一列都有值，读出来时如果哪个字段是 null，就一定是映射出了问题，而不是数据本身为空。
     *
     * @param columnValuePairs 需要指定值的列：列名, 值, 列名, 值 ...
     */
    protected Row seed(String table, Object... columnValuePairs) throws SQLException {
        Map<String, Object> overrides = new LinkedHashMap<>();
        for (int i = 0; i < columnValuePairs.length; i += 2) {
            overrides.put((String) columnValuePairs[i], columnValuePairs[i + 1]);
        }
        try (Connection connection = dataSource.getConnection()) {
            List<String> columns = new ArrayList<>();
            List<Object> params = new ArrayList<>();
            DatabaseMetaData meta = connection.getMetaData();
            try (ResultSet rs = meta.getColumns(connection.getCatalog(), null, table, null)) {
                while (rs.next()) {
                    if ("YES".equalsIgnoreCase(rs.getString("IS_AUTOINCREMENT"))) {
                        continue;
                    }
                    String name = rs.getString("COLUMN_NAME");
                    columns.add(name);
                    params.add(overrides.containsKey(name)
                            ? overrides.get(name)
                            : defaultValue(rs.getInt("DATA_TYPE"), rs.getString("TYPE_NAME"), rs.getInt("COLUMN_SIZE")));
                }
            }
            if (columns.isEmpty()) {
                throw new IllegalStateException("表不存在或没有可插入的列: " + table);
            }
            StringBuilder sql = new StringBuilder("INSERT INTO `").append(table).append("` (");
            StringBuilder marks = new StringBuilder();
            for (int i = 0; i < columns.size(); i++) {
                sql.append(i == 0 ? "" : ", ").append('`').append(columns.get(i)).append('`');
                marks.append(i == 0 ? "" : ", ").append('?');
            }
            sql.append(") VALUES (").append(marks).append(')');
            try (PreparedStatement ps = connection.prepareStatement(sql.toString(), Statement.RETURN_GENERATED_KEYS)) {
                for (int i = 0; i < params.size(); i++) {
                    ps.setObject(i + 1, params.get(i));
                }
                ps.executeUpdate();
                int id;
                try (ResultSet keys = ps.getGeneratedKeys()) {
                    keys.next();
                    id = keys.getInt(1);
                }
                Map<String, Object> values = new LinkedHashMap<>();
                for (int i = 0; i < columns.size(); i++) {
                    values.put(columns.get(i), params.get(i));
                }
                return new Row(id, values);
            }
        }
    }

    private static Object defaultValue(int sqlType, String typeName, int size) {
        switch (sqlType) {
            case Types.TINYINT:
            case Types.SMALLINT:
            case Types.INTEGER:
            case Types.BIGINT:
            case Types.BIT:
            case Types.BOOLEAN:
            case Types.DECIMAL:
            case Types.NUMERIC:
                return 1;
            case Types.DATE:
                return "2099-01-01";
            case Types.TIME:
                return "12:00:00";
            case Types.TIMESTAMP:
                // MySQL 的 DATETIME 与 TIMESTAMP 在 JDBC 里是同一个类型，按类型名区分
                return "TIMESTAMP".equalsIgnoreCase(typeName) ? FUTURE_TIMESTAMP : FUTURE;
            default:
                String value = "v" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
                return size > 0 && value.length() > size ? value.substring(0, size) : value;
        }
    }

    protected static Object[] with(Object[] base, Object... extra) {
        Object[] all = new Object[base.length + extra.length];
        System.arraycopy(base, 0, all, 0, base.length);
        System.arraycopy(extra, 0, all, base.length, extra.length);
        return all;
    }

    // ---------- 各表的测试数据 ----------

    protected Row seedRoom() throws SQLException {
        return seed("chat_room");
    }

    protected Row seedUser() throws SQLException {
        return seed("user");
    }

    protected Row seedAdmin() throws SQLException {
        return seed("admin");
    }

    protected Row seedSeat(Row room, Row user, Object... extra) throws SQLException {
        return seed("seat", with(new Object[]{"room_id", room.id(), "user_id", user.id()}, extra));
    }

    protected Row seedReservation(Row user, Row seat, Object... extra) throws SQLException {
        return seed("reservation", with(new Object[]{"user_id", user.id(), "seat_id", seat.id()}, extra));
    }

    protected Row seedMessage(Row room, Row user, Object... extra) throws SQLException {
        return seed("chat_message", with(new Object[]{"room_id", room.id(), "user_id", user.id()}, extra));
    }

    protected Row seedFeedback(Row reporter, Row target, Row room, Object... extra) throws SQLException {
        return seed("feedback", with(new Object[]{
                "reporter_id", reporter.id(),
                "target_user_id", target == null ? reporter.id() : target.id(),
                "room_id", room == null ? null : room.id()}, extra));
    }

    protected Row seedNotice(Object... extra) throws SQLException {
        return seed("notice", extra);
    }
}
