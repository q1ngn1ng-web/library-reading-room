package com.example.it;

import com.example.dao.AdminDao;
import com.example.dao.ChatMessageDao;
import com.example.dao.ChatRoomDao;
import com.example.dao.FeedbackDao;
import com.example.dao.NoticeDao;
import com.example.dao.ReservationDao;
import com.example.dao.SeatDao;
import com.example.dao.UserDao;
import com.example.entity.ChatMessage;
import com.example.entity.Feedback;
import com.example.entity.Notice;
import com.example.entity.Params;
import com.example.entity.Reservation;
import com.example.entity.Seat;
import com.example.entity.User;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import org.springframework.beans.factory.annotation.Autowired;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.sql.Connection;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import static com.example.it.RoundTrip.assertFullyMapped;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 映射回归：每一条自定义查询都对着真实的 MySQL 跑一遍，断言返回的实体"每个入库字段都有值"。
 *
 * 为什么必须有这一层：现有的单测都是对 DAO 打桩，验证的是"代码按作者的假设调用了 DAO"，
 * 验证不了"这条 SQL 读出来的字段是不是对的"。列名没映射上时，查询不报错、字段是 null，
 * 只有真实数据库才能暴露。
 *
 * 登记规则：数据访问接口上声明的每一个方法，都必须在这里登记——
 * 要么是一条往返用例（返回实体），要么是一条冒烟用例（更新、计数这类不返回实体的查询）。
 * {@link #everyCustomQueryIsRegistered()} 会用反射核对，漏登记会让测试失败并指出方法名。
 */
@Tag("it")
class MapperRoundTripIT extends AbstractIntegrationTest {

    @Autowired
    private AdminDao adminDao;
    @Autowired
    private ChatMessageDao chatMessageDao;
    @Autowired
    private ChatRoomDao chatRoomDao;
    @Autowired
    private FeedbackDao feedbackDao;
    @Autowired
    private NoticeDao noticeDao;
    @Autowired
    private ReservationDao reservationDao;
    @Autowired
    private SeatDao seatDao;
    @Autowired
    private UserDao userDao;

    @FunctionalInterface
    private interface Call {
        Object run() throws Exception;
    }

    private static final class Case {
        final boolean returnsEntity;
        final String note;
        final Call call;
        final String[] extraRequired;
        final String[] notSelected;

        Case(boolean returnsEntity, String note, Call call, String[] extraRequired, String[] notSelected) {
            this.returnsEntity = returnsEntity;
            this.note = note;
            this.call = call;
            this.extraRequired = extraRequired;
            this.notSelected = notSelected;
        }
    }

    private static final String[] NONE = {};

    private static Case entity(String note, Call call, String... extraRequired) {
        return new Case(true, note, call, extraRequired, NONE);
    }

    /** 这条查询有意不取某些列：这些字段允许为 null，但必须在这里写出来 */
    private static Case projecting(String note, String[] notSelected, Call call) {
        return new Case(true, note, call, NONE, notSelected);
    }

    private static Case smoke(String note, Call call) {
        return new Case(false, note, call, NONE, NONE);
    }

    private Map<String, Case> registry;

    private Map<String, Case> registry() {
        if (registry == null) {
            registry = build();
        }
        return registry;
    }

    private Map<String, Case> build() {
        Map<String, Case> r = new LinkedHashMap<>();

        // ---------- AdminDao ----------
        r.put("AdminDao.findByName", entity("按用户名查管理员（登录用）", () -> {
            Row row = seedAdmin();
            return adminDao.findByName(row.text("username"));
        }));

        // ---------- ChatMessageDao ----------
        r.put("ChatMessageDao.findByRoomId", entity("按房间取历史消息（分页）", () -> {
            Row room = seedRoom();
            Row user = seedUser();
            Row message = seedMessage(room, user);
            return pick(chatMessageDao.findByRoomId(room.id(), 0, 10), message.id());
        }));

        // ---------- ChatRoomDao ----------
        r.put("ChatRoomDao.countActiveRooms", smoke("可用聊天室数（看板用）", () -> {
            seedRoom();
            return chatRoomDao.countActiveRooms() > 0;
        }));

        // ---------- FeedbackDao ----------
        r.put("FeedbackDao.findList", entity("管理端举报列表（联表带出举报人、对象、楼层名）", () -> {
            Row reporter = seedUser();
            Row target = seedUser();
            Row room = seedRoom();
            Row feedback = seedFeedback(reporter, target, room);
            return pick(feedbackDao.findList(feedback.num("status")), feedback.id());
        }, "reporterName", "targetName", "roomName"));
        r.put("FeedbackDao.findByReporterId", projecting("我的举报列表（面向读者，有意不取被举报消息 id 与处理人 id）",
                new String[]{"targetMessageId", "handledBy"}, () -> {
            Row reporter = seedUser();
            Row feedback = seedFeedback(reporter, null, seedRoom());
            return pick(feedbackDao.findByReporterId(reporter.id()), feedback.id());
        }));
        r.put("FeedbackDao.clearReporter", smoke("举报人置空（删除用户后按匿名保留）", () -> {
            Row reporter = seedUser();
            Row feedback = seedFeedback(reporter, null, null);
            int changed = feedbackDao.clearReporter(reporter.id());
            return changed == 1 && feedbackDao.selectByPrimaryKey(feedback.id()).getReporterId() == null;
        }));
        r.put("FeedbackDao.countPending", smoke("待处理举报数", () -> {
            Row reporter = seedUser();
            seedFeedback(reporter, null, null, "status", 0);
            return feedbackDao.countPending() > 0;
        }));

        // ---------- NoticeDao ----------
        r.put("NoticeDao.findBySearch", entity("公告检索（可按标题过滤）", () -> {
            Row notice = seedNotice();
            return pick(noticeDao.findBySearch(null), notice.id());
        }));
        r.put("NoticeDao.findTop3", entity("最新三条公告", () -> {
            // 排序键是字符串：让这条排在所有默认生成的 'v...' 之前
            Row notice = seedNotice("time", "zzzzzzzzzz");
            return pick(noticeDao.findTop3(), notice.id());
        }));

        // ---------- ReservationDao ----------
        r.put("ReservationDao.findCurrentByUserId", entity("查用户当前活跃预约", () -> {
            Row user = seedUser();
            Row seat = seedSeat(seedRoom(), user);
            seedReservation(user, seat, "status", 1);
            return reservationDao.findCurrentByUserId(user.id());
        }));
        r.put("ReservationDao.findHistoryByUserId", entity("用户的预约历史", () -> {
            Row user = seedUser();
            Row seat = seedSeat(seedRoom(), user);
            Row reservation = seedReservation(user, seat);
            return pick(reservationDao.findHistoryByUserId(user.id()), reservation.id());
        }));
        r.put("ReservationDao.findHistoryByUserIdAndStatus", entity("按状态查预约历史", () -> {
            Row user = seedUser();
            Row seat = seedSeat(seedRoom(), user);
            Row reservation = seedReservation(user, seat, "status", 6);
            return pick(reservationDao.findHistoryByUserIdAndStatus(user.id(), 6), reservation.id());
        }));
        r.put("ReservationDao.findTimeoutReservations", entity("查超时未签到的预约（定时释放用）", () -> {
            Row user = seedUser();
            Row seat = seedSeat(seedRoom(), user);
            Row reservation = seedReservation(user, seat, "status", 1, "timeout_at", PAST);
            return pick(reservationDao.findTimeoutReservations(new Date()), reservation.id());
        }));
        r.put("ReservationDao.findExpiredCheckedIn", entity("查已签到但时段结束的预约（兜底结算用）", () -> {
            Row user = seedUser();
            Row seat = seedSeat(seedRoom(), user);
            Row reservation = seedReservation(user, seat, "status", 5, "end_time", PAST);
            return pick(reservationDao.findExpiredCheckedIn(new Date()), reservation.id());
        }));
        r.put("ReservationDao.findActiveByRoomId", entity("查某楼层的全部活跃预约（整层禁用时作废用）", () -> {
            Row room = seedRoom();
            Row user = seedUser();
            Row seat = seedSeat(room, user);
            Row reservation = seedReservation(user, seat, "status", 5);
            return pick(reservationDao.findActiveByRoomId(room.id()), reservation.id());
        }));
        r.put("ReservationDao.findBySearch", entity("管理端预约检索（联表带出用户名）", () -> {
            Row user = seedUser();
            Row seat = seedSeat(seedRoom(), user);
            Row reservation = seedReservation(user, seat);
            Params params = new Params();
            params.setUserId(user.id());
            return pick(reservationDao.findBySearch(params), reservation.id());
        }));
        r.put("ReservationDao.transition", smoke("通用状态迁移（带前置状态）：第二次影响 0 行", () -> {
            Row user = seedUser();
            Row seat = seedSeat(seedRoom(), user);
            Row reservation = seedReservation(user, seat, "status", 1);
            int first = reservationDao.transition(reservation.id(), 1, 4);
            int second = reservationDao.transition(reservation.id(), 1, 4);
            return first == 1 && second == 0
                    && reservationDao.selectByPrimaryKey(reservation.id()).getStatus() == 4;
        }));
        r.put("ReservationDao.transitionWithStart", smoke("签到（带前置状态，写实际开始时间）", () -> {
            Row user = seedUser();
            Row seat = seedSeat(seedRoom(), user);
            Row reservation = seedReservation(user, seat, "status", 1);
            int changed = reservationDao.transitionWithStart(reservation.id(), 1, 5, new Date());
            Reservation after = reservationDao.selectByPrimaryKey(reservation.id());
            return changed == 1 && after.getStatus() == 5 && after.getRealStartTime() != null;
        }));
        r.put("ReservationDao.transitionWithEnd", smoke("退座（带前置状态，写实际结束时间）", () -> {
            Row user = seedUser();
            Row seat = seedSeat(seedRoom(), user);
            Row reservation = seedReservation(user, seat, "status", 5);
            int changed = reservationDao.transitionWithEnd(reservation.id(), 5, 6, new Date());
            Reservation after = reservationDao.selectByPrimaryKey(reservation.id());
            return changed == 1 && after.getStatus() == 6 && after.getRealEndTime() != null;
        }));
        r.put("ReservationDao.releaseActive", smoke("管理员作废：已预约或已签到都可以", () -> {
            Row user = seedUser();
            Row seat = seedSeat(seedRoom(), user);
            Row reservation = seedReservation(user, seat, "status", 5);
            int changed = reservationDao.releaseActive(reservation.id(), 7);
            return changed == 1 && reservationDao.selectByPrimaryKey(reservation.id()).getStatus() == 7;
        }));
        r.put("ReservationDao.findActiveByUserId", entity("某用户的活跃预约（删除用户前用）", () -> {
            Row user = seedUser();
            Row seat = seedSeat(seedRoom(), user);
            Row reservation = seedReservation(user, seat, "status", 1);
            return pick(reservationDao.findActiveByUserId(user.id()), reservation.id());
        }));
        r.put("ReservationDao.findOccupiedSeatsWithoutReservation", entity("对账：占用态却没有活跃预约的座位", () -> {
            Row seat = seedSeat(seedRoom(), seedUser(), "status", 1);
            return pick(reservationDao.findOccupiedSeatsWithoutReservation(), seat.id());
        }));
        r.put("ReservationDao.findActiveReservationsWithoutOccupiedSeat", entity("对账：有活跃预约但座位不是占用态", () -> {
            Row user = seedUser();
            Row seat = seedSeat(seedRoom(), user, "status", 0);
            Row reservation = seedReservation(user, seat, "status", 1);
            return pick(reservationDao.findActiveReservationsWithoutOccupiedSeat(), reservation.id());
        }));
        r.put("ReservationDao.countAll", smoke("预约总数", () -> {
            Row user = seedUser();
            seedReservation(user, seedSeat(seedRoom(), user));
            return reservationDao.countAll() > 0;
        }));
        r.put("ReservationDao.countActiveReservations", smoke("活跃预约数", () -> {
            Row user = seedUser();
            seedReservation(user, seedSeat(seedRoom(), user), "status", 1);
            return reservationDao.countActiveReservations() > 0;
        }));
        r.put("ReservationDao.countByDate", smoke("按日期统计预约数", () -> {
            Row user = seedUser();
            seedReservation(user, seedSeat(seedRoom(), user), "start_time", "2026-12-07 10:00:00");
            return reservationDao.countByDate("2026-12-07") > 0;
        }));

        // ---------- SeatDao ----------
        r.put("SeatDao.findByRoomId", entity("按楼层查座位", () -> {
            Row room = seedRoom();
            Row seat = seedSeat(room, seedUser());
            return pick(seatDao.findByRoomId(room.id()), seat.id());
        }));
        r.put("SeatDao.findByRoomIdAndNumber", entity("按楼层与座位号查座位（助手代约用）", () -> {
            Row room = seedRoom();
            Row seat = seedSeat(room, seedUser());
            return seatDao.findByRoomIdAndNumber(room.id(), seat.num("number"));
        }));
        r.put("SeatDao.findByFeature", entity("按属性查空座（助手用）", () -> {
            Row room = seedRoom();
            Row seat = seedSeat(room, seedUser(), "status", 0, "features", "WINDOW,POWER");
            return pick(seatDao.findByFeature(room.id(), "WINDOW"), seat.id());
        }));
        r.put("SeatDao.findQuietSeats", entity("查安静座（邻座与对面都无人）", () -> {
            Row room = seedRoom();
            Row seat = seedSeat(room, seedUser(), "status", 0, "number", 1);
            return pick(seatDao.findQuietSeats(room.id(), 10), seat.id());
        }));
        r.put("SeatDao.findAllRooms", smoke("全部楼层号", () -> {
            Row room = seedRoom();
            seedSeat(room, seedUser());
            return seatDao.findAllRooms().contains(room.id());
        }));
        r.put("SeatDao.updateSeatStatus", smoke("改座位状态", () -> {
            Row seat = seedSeat(seedRoom(), seedUser());
            seatDao.updateSeatStatus(seat.id(), 3);
            return seatDao.selectByPrimaryKey(seat.id()).getStatus() == 3;
        }));
        r.put("SeatDao.tryUpdateStatus", smoke("条件更新座位状态（防超卖）：前置状态不匹配时影响 0 行", () -> {
            Row seat = seedSeat(seedRoom(), seedUser(), "status", 0);
            int first = seatDao.tryUpdateStatus(seat.id(), 0, 1);
            int second = seatDao.tryUpdateStatus(seat.id(), 0, 1);
            return first == 1 && second == 0;
        }));
        r.put("SeatDao.batchUpdateSeatStatus", smoke("整层改座位状态", () -> {
            Row room = seedRoom();
            Row seat = seedSeat(room, seedUser());
            seatDao.batchUpdateSeatStatus(room.id(), 3);
            return seatDao.selectByPrimaryKey(seat.id()).getStatus() == 3;
        }));

        // ---------- UserDao ----------
        r.put("UserDao.findBySearch", entity("用户检索（可按用户名、手机、角色过滤）", () -> {
            Row user = seedUser();
            Params params = new Params();
            params.setUsername(user.text("username"));
            return pick(userDao.findBySearch(params), user.id());
        }));
        r.put("UserDao.findByName", entity("按用户名查用户（登录用）", () -> {
            Row user = seedUser();
            return userDao.findByName(user.text("username"));
        }));
        r.put("UserDao.findAll", entity("全部用户", () -> {
            Row user = seedUser();
            return pick(userDao.findAll(), user.id());
        }));

        return r;
    }

    @TestFactory
    Stream<DynamicTest> everyRegisteredQueryRunsAgainstRealDatabase() {
        return registry().entrySet().stream().map(entry -> {
            Case testCase = entry.getValue();
            String title = entry.getKey() + " —— " + testCase.note;
            return DynamicTest.dynamicTest(title, () -> {
                Object result = testCase.call.run();
                if (testCase.returnsEntity) {
                    assertFullyMapped(result, testCase.extraRequired, testCase.notSelected);
                } else {
                    assertEquals(Boolean.TRUE, result, "冒烟用例里的断言没有通过");
                }
            });
        });
    }

    /** 守卫：数据访问接口上新增了查询却没登记，测试失败并指出方法名 */
    @Test
    void everyCustomQueryIsRegistered() {
        Set<String> declared = new LinkedHashSet<>();
        for (Class<?> dao : List.of(AdminDao.class, ChatMessageDao.class, ChatRoomDao.class, FeedbackDao.class,
                NoticeDao.class, ReservationDao.class, SeatDao.class, UserDao.class)) {
            for (Method method : dao.getDeclaredMethods()) {
                declared.add(dao.getSimpleName() + "." + method.getName());
            }
        }
        Set<String> registered = registry().keySet();

        Set<String> missing = new LinkedHashSet<>(declared);
        missing.removeAll(registered);
        assertTrue(missing.isEmpty(), "数据访问接口上有未登记的自定义查询，请在 registry() 里补一条用例: " + missing);

        Set<String> stale = new LinkedHashSet<>(registered);
        stale.removeAll(declared);
        assertTrue(stale.isEmpty(), "登记了已经不存在的查询，请删除: " + stale);
    }

    /** 通用 Mapper 自动生成的查询（selectByPrimaryKey 等）自带"列 → 属性"映射，同样要每个字段有值 */
    @Test
    void genericMapperQueriesAreAlsoFullyMapped() throws Exception {
        Row room = seedRoom();
        Row user = seedUser();
        Row seat = seedSeat(room, user);
        Row reservation = seedReservation(user, seat);
        Row message = seedMessage(room, user);
        Row feedback = seedFeedback(user, user, room);
        Row notice = seedNotice();
        Row admin = seedAdmin();

        assertFullyMapped(chatRoomDao.selectByPrimaryKey(room.id()));
        assertFullyMapped(userDao.selectByPrimaryKey(user.id()));
        assertFullyMapped(adminDao.selectByPrimaryKey(admin.id()));
        assertFullyMapped(seatDao.selectByPrimaryKey(seat.id()));
        assertFullyMapped(reservationDao.selectByPrimaryKey(reservation.id()));
        assertFullyMapped(chatMessageDao.selectByPrimaryKey(message.id()));
        assertFullyMapped(feedbackDao.selectByPrimaryKey(feedback.id()));
        assertFullyMapped(noticeDao.selectByPrimaryKey(notice.id()));
    }

    /**
     * 工具自检：把映射开关关掉再跑一条手写的 select *，工具必须报出没映射上的字段名。
     * 没有这一条的话，"工具一直是通过的"可能只是因为它压根没能力发现问题。
     */
    @Test
    void toolReportsUnmappedFieldsWhenSwitchIsOff() throws Exception {
        Row seat = seedSeat(seedRoom(), seedUser());

        Seat off = probe(false).openSession().getMapper(SeatProbe.class).byId(seat.id());
        AssertionError error = assertThrows(AssertionError.class, () -> assertFullyMapped(off));
        assertTrue(error.getMessage().contains("roomId"), error.getMessage());
        assertTrue(error.getMessage().contains("userId"), error.getMessage());

        Seat on = probe(true).openSession().getMapper(SeatProbe.class).byId(seat.id());
        assertDoesNotThrow(() -> assertFullyMapped(on));
    }

    /** 一个独立的 MyBatis 会话工厂：只受传入的开关控制，不受应用配置影响 */
    private SqlSessionFactory probe(boolean camelCase) {
        Environment environment = new Environment("probe", new JdbcTransactionFactory(), dataSource);
        Configuration configuration = new Configuration(environment);
        configuration.setMapUnderscoreToCamelCase(camelCase);
        configuration.addMapper(SeatProbe.class);
        return new SqlSessionFactoryBuilder().build(configuration);
    }

    private static <T> T pick(List<T> list, int id) {
        List<Integer> ids = new ArrayList<>();
        for (T item : list) {
            try {
                Field field = item.getClass().getDeclaredField("id");
                field.setAccessible(true);
                int itemId = ((Number) field.get(item)).intValue();
                ids.add(itemId);
                if (itemId == id) {
                    return item;
                }
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException(e);
            }
        }
        throw new AssertionError("查询结果里没有刚插入的那一行 id=" + id + "，结果里的 id: " + ids);
    }
}
