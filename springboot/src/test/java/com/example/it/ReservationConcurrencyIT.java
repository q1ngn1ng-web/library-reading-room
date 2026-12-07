package com.example.it;

import com.example.dao.FeedbackDao;
import com.example.dao.ReservationDao;
import com.example.dao.SeatDao;
import com.example.entity.Feedback;
import com.example.entity.Params;
import com.example.entity.Reservation;
import com.example.service.ReservationService;
import com.example.service.UserService;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 预约写路径在真实数据库上的回归：并发、时段规则、楼层检索、删除用户联动、对账。
 */
@Tag("it")
class ReservationConcurrencyIT extends AbstractIntegrationTest {

    private static final int ROUNDS = 100;

    @Autowired
    private ReservationService reservationService;
    @Autowired
    private ReservationDao reservationDao;
    @Autowired
    private SeatDao seatDao;
    @Autowired
    private UserService userService;
    @Autowired
    private FeedbackDao feedbackDao;

    private Row activeReservation() throws SQLException {
        Row user = seedUser();
        // 线上座位的 user_id 一直是空的（残留列）：填了会在删用户时撞外键
        Row seat = seedSeat(seedRoom(), user, "status", 1, "user_id", null);
        Row reservation = seedReservation(user, seat, "status", 1,
                "start_time", FUTURE, "end_time", FUTURE, "timeout_at", FUTURE);
        return new Row(reservation.id(), new java.util.LinkedHashMap<>(java.util.Map.of(
                "userId", user.id(), "seatId", seat.id())));
    }

    /** 把一次调用归类成：成功 / 并发冲突 / 业务拒绝 / 其它错误 */
    private static String outcome(Supplier<com.example.common.Result> call) {
        try {
            return "0".equals(call.get().getCode()) ? "ok" : "rejected";
        } catch (com.example.exception.ReservationConflictException e) {
            return "conflict";
        } catch (RuntimeException e) {
            return "error:" + e.getClass().getSimpleName();
        }
    }

    @Test
    void concurrentCancelAndCheckIn_alwaysEndConsistent() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        List<Integer> seatIds = new ArrayList<>();
        List<Integer> reservationIds = new ArrayList<>();
        int cancelled = 0;
        int checkedIn = 0;
        try {
            for (int round = 0; round < ROUNDS; round++) {
                Row reservation = activeReservation();
                int reservationId = reservation.id();
                int userId = reservation.num("userId");
                int seatId = reservation.num("seatId");
                seatIds.add(seatId);
                reservationIds.add(reservationId);

                CountDownLatch ready = new CountDownLatch(2);
                CountDownLatch go = new CountDownLatch(1);
                Future<String> cancel = pool.submit(() -> {
                    ready.countDown();
                    go.await();
                    return outcome(() -> reservationService.cancel(reservationId, userId));
                });
                Future<String> checkIn = pool.submit(() -> {
                    ready.countDown();
                    go.await();
                    return outcome(() -> reservationService.checkIn(reservationId, userId));
                });
                ready.await();
                go.countDown();
                String cancelResult = cancel.get(20, TimeUnit.SECONDS);
                String checkInResult = checkIn.get(20, TimeUnit.SECONDS);

                boolean cancelWon = "ok".equals(cancelResult);
                boolean checkInWon = "ok".equals(checkInResult);
                assertNotEquals(cancelWon, checkInWon,
                        "第 " + round + " 轮：取消与签到必须恰好成功一个（取消=" + cancelResult + "，签到=" + checkInResult + "）");

                int status = reservationDao.selectByPrimaryKey(reservationId).getStatus();
                int seatStatus = seatDao.selectByPrimaryKey(seatId).getStatus();
                if (cancelWon) {
                    cancelled++;
                    assertEquals(4, status, "取消成功 → 预约已取消");
                    assertEquals(0, seatStatus, "取消成功 → 座位可预约");
                } else {
                    checkedIn++;
                    assertEquals(5, status, "签到成功 → 预约已签到");
                    assertEquals(2, seatStatus, "签到成功 → 座位使用中");
                }
            }
        } finally {
            pool.shutdownNow();
        }
        assertTrue(cancelled > 0 && checkedIn > 0, "两种结果都应出现过（取消 " + cancelled + "，签到 " + checkedIn + "）");

        // 对账：本次用例涉及的座位与预约都不应出现在悬空列表里
        Set<Integer> danglingSeats = reservationDao.findOccupiedSeatsWithoutReservation().stream()
                .map(seat -> seat.getId()).collect(Collectors.toSet());
        Set<Integer> orphanReservations = reservationDao.findActiveReservationsWithoutOccupiedSeat().stream()
                .map(r -> r.getId()).collect(Collectors.toSet());
        assertTrue(Collections.disjoint(danglingSeats, new HashSet<>(seatIds)), "出现悬空座位: " + danglingSeats);
        assertTrue(Collections.disjoint(orphanReservations, new HashSet<>(reservationIds)), "出现无座位的活跃预约: " + orphanReservations);
    }

    @Test
    void reconciliationFindsASeatOccupiedWithoutReservation() throws Exception {
        Row seat = seedSeat(seedRoom(), seedUser(), "status", 2);
        Set<Integer> dangling = reservationDao.findOccupiedSeatsWithoutReservation().stream()
                .map(s -> s.getId()).collect(Collectors.toSet());
        assertTrue(dangling.contains(seat.id()), "人为制造的悬空座位应被查出");
    }

    @Test
    void endTimeOneYearLater_isRejectedAndSeatStaysAvailable() throws Exception {
        Row user = seedUser();
        Row seat = seedSeat(seedRoom(), user, "status", 0);
        Reservation request = new Reservation();
        request.setUserId(user.id());
        request.setSeatId(seat.id());
        request.setStartTime(new Date());
        request.setEndTime(new Date(System.currentTimeMillis() + 365L * 24 * 3600_000L));

        com.example.common.Result result = reservationService.reserve(request);

        assertEquals("-1", result.getCode());
        assertTrue(result.getMsg().contains("12 小时"), result.getMsg());
        assertEquals(0, seatDao.selectByPrimaryKey(seat.id()).getStatus(), "被拒绝的预约不得占用座位");
    }

    @Test
    void floorSearchReturnsOnlyThatFloorsReservations() throws Exception {
        Row user = seedUser();
        Row first = seedSeat(seedRoom(), user);
        Row second = seedSeat(seedRoom(), user);
        seedReservation(user, first);
        seedReservation(user, second);

        Params params = new Params();
        params.setFloorNumber(first.num("room_id"));
        List<Reservation> found = reservationDao.findBySearch(params);

        assertEquals(1, found.size(), "只返回座位位于该楼层的预约");
        assertEquals(first.id(), found.get(0).getSeatId());

        Params none = new Params();
        none.setFloorNumber(9999);
        assertTrue(reservationDao.findBySearch(none).isEmpty(), "不存在的楼层返回空，而不是报错");
    }

    @Test
    void deleteUser_settlesReservationsReleasesSeatsAndAnonymisesFeedback() throws Exception {
        Row room = seedRoom();
        Row user = seedUser();
        Row seat = seedSeat(room, user, "status", 2, "user_id", null);
        Row reservation = seedReservation(user, seat, "status", 5,
                "start_time", PAST, "end_time", FUTURE, "timeout_at", PAST, "real_start_time", PAST);
        Row feedback = seedFeedback(user, user, room);

        userService.delete(user.id());

        assertNull(reservationDao.selectByPrimaryKey(reservation.id()), "预约记录随用户级联删除");
        assertEquals(0, seatDao.selectByPrimaryKey(seat.id()).getStatus(), "座位立即回到可预约（删除前先经结算器释放）");
        Feedback kept = feedbackDao.selectByPrimaryKey(feedback.id());
        assertNotNull(kept, "举报保留");
        assertNull(kept.getReporterId(), "举报人置空，按匿名处理");
        assertNull(userService.findById(user.id()));
    }

    @Test
    void deleteUserWithoutActiveReservation_changesNoSeat() throws Exception {
        Row room = seedRoom();
        Row user = seedUser();
        Row free = seedSeat(room, user, "status", 0, "user_id", null);
        Row disabled = seedSeat(room, user, "status", 3, "user_id", null);

        userService.delete(user.id());

        assertEquals(0, seatDao.selectByPrimaryKey(free.id()).getStatus());
        assertEquals(3, seatDao.selectByPrimaryKey(disabled.id()).getStatus());
    }
}
