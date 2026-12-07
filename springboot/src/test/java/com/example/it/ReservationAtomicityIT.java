package com.example.it;

import com.example.dao.ReservationDao;
import com.example.entity.Reservation;
import com.example.entity.ReservationStatus;
import com.example.service.ReservationNotifier;
import com.example.service.ReservationSettler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.mock.mockito.MockBean;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * 结算的原子性：让"座位释放"这一步真的失败，验证"预约状态变更"跟着回滚、通知也没有发出去。
 *
 * 失败不是靠打桩造出来的：给目标座位加一条 CHECK 约束，让"把它改成空闲"的那条 UPDATE 在数据库层面报错。
 * 这样验证的是真实事务的行为。通知器换成打桩对象，只为了能断言"没有调用"。
 */
@Tag("it")
class ReservationAtomicityIT extends AbstractIntegrationTest {

    private static final String CONSTRAINT = "it_fail_seat_release";

    @Autowired
    private ReservationDao reservationDao;

    @Autowired
    private ReservationSettler settler;

    @MockBean
    private ReservationNotifier notifier;

    @AfterEach
    void dropConstraint() throws SQLException {
        try (Connection connection = dataSource.getConnection(); Statement statement = connection.createStatement()) {
            statement.execute("ALTER TABLE seat DROP CHECK " + CONSTRAINT);
        }
    }

    @Test
    void seatUpdateFailure_rollsBackReservationAndSendsNoNotification() throws Exception {
        Row user = seedUser();
        Row seat = seedSeat(seedRoom(), user, "status", 2, "user_id", null);
        Row reservation = seedReservation(user, seat, "status", 5);
        // 一条 CHECK 约束：这张座位一旦被改成"空闲"就报错。约束对其它座位恒成立，不影响别的用例。
        // （不用触发器：开启二进制日志时建触发器需要 SUPER 权限，测试账号不该有）
        try (Connection connection = dataSource.getConnection(); Statement statement = connection.createStatement()) {
            // 约束不能引用自增列（MySQL 的规定），所以用"楼层 + 座位号"来指认这张座位
            statement.execute("ALTER TABLE seat ADD CONSTRAINT " + CONSTRAINT
                    + " CHECK (room_id <> " + seat.num("room_id") + " OR number <> " + seat.num("number")
                    + " OR status <> 0)");
        }

        Reservation before = reservationDao.selectByPrimaryKey(reservation.id());
        // 异常类型取决于 MyBatis 与 Spring 的异常转换细节，这里只要求"座位这一步确实在数据库层面失败了"
        RuntimeException failure = assertThrows(RuntimeException.class,
                () -> settler.settle(before, ReservationStatus.COMPLETED, "预约时段已结束"));
        assertTrue(failure.getMessage().contains("Check constraint"), failure.getMessage());

        assertEquals(5, reservationDao.selectByPrimaryKey(reservation.id()).getStatus(),
                "预约状态变更必须跟着回滚：不能出现'预约已结算、座位还占着'的中间态");
        assertEquals(2, seatDaoStatus(seat.id()), "座位保持原样");
        verifyNoInteractions(notifier);
    }

    private int seatDaoStatus(int seatId) throws SQLException {
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement();
             java.sql.ResultSet rs = statement.executeQuery("SELECT status FROM seat WHERE id = " + seatId)) {
            rs.next();
            return rs.getInt(1);
        }
    }
}
