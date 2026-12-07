package com.example.service.impl;

import com.example.common.Result;
import com.example.dao.ReservationDao;
import com.example.dao.SeatDao;
import com.example.entity.Reservation;
import com.example.entity.ReservationStatus;
import com.example.entity.Seat;
import com.example.exception.ReservationConflictException;
import com.example.service.ReservationSettler;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Date;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 预约写路径：时段规则、带前置状态的状态迁移、冲突处理、读路径的惰性结算。
 * 结算本身（预约 + 座位 + 通知）由 ReservationSettler 负责，这里验证服务层是否正确地调用它。
 */
@ExtendWith(MockitoExtension.class)
class ReservationServiceImplTest {

    @Mock
    private ReservationDao reservationDao;

    @Mock
    private SeatDao seatDao;

    @Mock
    private ReservationSettler settler;

    @InjectMocks
    private ReservationServiceImpl service;

    private static final Date FUTURE = new Date(System.currentTimeMillis() + 3600_000);
    private static final Date PAST = new Date(System.currentTimeMillis() - 3600_000);

    private Reservation activeReservation(int status) {
        Reservation r = new Reservation();
        r.setId(100);
        r.setUserId(1);
        r.setSeatId(7);
        r.setStatus(status);
        r.setStartTime(PAST);
        r.setEndTime(FUTURE);          // 时段内
        r.setTimeoutAt(FUTURE);        // 未超签到时限
        return r;
    }

    private Reservation request(Date start, long durationMs) {
        Reservation req = new Reservation();
        req.setUserId(1);
        req.setSeatId(7);
        req.setStartTime(start);
        req.setEndTime(new Date(start.getTime() + durationMs));
        return req;
    }

    private void seatAvailable() {
        Seat seat = new Seat();
        seat.setId(7);
        seat.setStatus(0);
        when(seatDao.selectByPrimaryKey(7)).thenReturn(seat);
        when(seatDao.tryUpdateStatus(7, 0, 1)).thenReturn(1);
    }

    // ---------- reserve：时段规则 ----------

    @Test
    void reserve_success_insertsWithServerComputedCheckinDeadline() {
        when(reservationDao.findCurrentByUserId(1)).thenReturn(null);
        seatAvailable();
        Date start = new Date();

        Result result = service.reserve(request(start, 2 * 3600_000L));

        assertEquals("Reservation created successfully.", result.getMsg());
        ArgumentCaptor<Reservation> captor = ArgumentCaptor.forClass(Reservation.class);
        verify(reservationDao).insert(captor.capture());
        Reservation saved = captor.getValue();
        assertEquals(1, saved.getStatus());
        assertEquals(start, saved.getStartTime(), "开始时间按客户端提交的值保存");
        assertEquals(start.getTime() + 30 * 60_000L, saved.getTimeoutAt().getTime(), "签到时限 = 开始时间 + 30 分钟");
    }

    @Test
    void reserve_rejectsEndTimeOneYearLater() {
        when(reservationDao.findCurrentByUserId(1)).thenReturn(null);
        Result result = service.reserve(request(new Date(), 365L * 24 * 3600_000L));
        assertTrue(result.getMsg().contains("最长 12 小时"), result.getMsg());
        verify(reservationDao, never()).insert(any());
        verify(seatDao, never()).tryUpdateStatus(anyInt(), anyInt(), anyInt());
    }

    @Test
    void reserve_rejectsTooShortDuration() {
        when(reservationDao.findCurrentByUserId(1)).thenReturn(null);
        Result result = service.reserve(request(new Date(), 5 * 60_000L));
        assertTrue(result.getMsg().contains("至少 10 分钟"), result.getMsg());
        verify(reservationDao, never()).insert(any());
    }

    @Test
    void reserve_rejectsStartTimeInThePast() {
        when(reservationDao.findCurrentByUserId(1)).thenReturn(null);
        Result result = service.reserve(request(new Date(System.currentTimeMillis() - 10 * 60_000L), 2 * 3600_000L));
        assertTrue(result.getMsg().contains("不能早于当前时间"), result.getMsg());
        verify(reservationDao, never()).insert(any());
    }

    @Test
    void reserve_rejectsStartTimeTooFarAhead() {
        when(reservationDao.findCurrentByUserId(1)).thenReturn(null);
        Result result = service.reserve(request(new Date(System.currentTimeMillis() + 13 * 3600_000L), 3600_000L));
        assertTrue(result.getMsg().contains("12 小时以内"), result.getMsg());
        verify(reservationDao, never()).insert(any());
    }

    @Test
    void reserve_allowsBookingLaterToday() {
        when(reservationDao.findCurrentByUserId(1)).thenReturn(null);
        seatAvailable();
        Date start = new Date(System.currentTimeMillis() + 3 * 3600_000L);

        Result result = service.reserve(request(start, 2 * 3600_000L));

        assertEquals("0", result.getCode());
        ArgumentCaptor<Reservation> captor = ArgumentCaptor.forClass(Reservation.class);
        verify(reservationDao).insert(captor.capture());
        assertEquals(start, captor.getValue().getStartTime(), "今天稍后的时段照常可约");
    }

    @Test
    void reserve_seatTaken_returnsFriendlyError() {
        when(reservationDao.findCurrentByUserId(1)).thenReturn(null);
        Seat seat = new Seat();
        seat.setId(7);
        seat.setStatus(0);
        when(seatDao.selectByPrimaryKey(7)).thenReturn(seat);
        when(seatDao.tryUpdateStatus(7, 0, 1)).thenReturn(0); // 抢占失败

        Result result = service.reserve(request(new Date(), 2 * 3600_000L));

        assertTrue(result.getMsg().contains("手慢了"));
        verify(reservationDao, never()).insert(any());
    }

    @Test
    void reserve_hasActiveReservation_rejected() {
        when(reservationDao.findCurrentByUserId(1)).thenReturn(activeReservation(5)); // 已签到且有效
        Result result = service.reserve(request(new Date(), 2 * 3600_000L));
        assertTrue(result.getMsg().contains("最多只能预约一个座位"));
        verify(seatDao, never()).tryUpdateStatus(anyInt(), anyInt(), anyInt());
    }

    @Test
    void reserve_seatMissing_error() {
        when(reservationDao.findCurrentByUserId(1)).thenReturn(null);
        when(seatDao.selectByPrimaryKey(99)).thenReturn(null);
        Reservation req = request(new Date(), 2 * 3600_000L);
        req.setSeatId(99);
        Result result = service.reserve(req);
        assertTrue(result.getMsg().contains("does not exist"));
    }

    // ---------- 签到 ----------

    @Test
    void checkIn_success_usesConditionalTransition() {
        when(reservationDao.selectByPrimaryKey(100)).thenReturn(activeReservation(1));
        when(reservationDao.transitionWithStart(eq(100), eq(1), eq(5), any(Date.class))).thenReturn(1);
        when(seatDao.tryUpdateStatus(7, 1, 2)).thenReturn(1);

        Result result = service.checkIn(100, 1);

        assertEquals("Check-in successful.", result.getData());
        verify(reservationDao).transitionWithStart(eq(100), eq(1), eq(5), any(Date.class));
        verify(seatDao).tryUpdateStatus(7, 1, 2);
    }

    @Test
    void checkIn_conflict_throwsAndDoesNotTouchSeat() {
        when(reservationDao.selectByPrimaryKey(100)).thenReturn(activeReservation(1));
        when(reservationDao.transitionWithStart(eq(100), eq(1), eq(5), any(Date.class))).thenReturn(0); // 被并发请求抢先

        assertThrows(ReservationConflictException.class, () -> service.checkIn(100, 1));
        verify(seatDao, never()).tryUpdateStatus(anyInt(), anyInt(), anyInt());
    }

    @Test
    void checkIn_wrongStatus_rejected() {
        when(reservationDao.selectByPrimaryKey(100)).thenReturn(activeReservation(5));
        Result result = service.checkIn(100, 1);
        assertTrue(result.getMsg().contains("Only active"));
        verify(reservationDao, never()).transitionWithStart(anyInt(), anyInt(), anyInt(), any());
    }

    @Test
    void checkin_other_users_reservation_denied() {
        when(reservationDao.selectByPrimaryKey(100)).thenReturn(activeReservation(1));
        Result result = service.checkIn(100, 2);
        assertTrue(result.getMsg().contains("无权操作他人的预约"));
    }

    // ---------- 退座 ----------

    @Test
    void checkout_success_releasesSeat() {
        Reservation r = activeReservation(5);
        r.setRealStartTime(PAST);
        when(reservationDao.selectByPrimaryKey(100)).thenReturn(r);
        when(reservationDao.transitionWithEnd(eq(100), eq(5), eq(6), any(Date.class))).thenReturn(1);
        when(seatDao.tryUpdateStatus(7, 2, 0)).thenReturn(1);

        Result result = service.checkout(100, 1);

        assertEquals("Check-out successful.", result.getData());
        verify(seatDao).tryUpdateStatus(7, 2, 0);
    }

    @Test
    void checkout_conflict_throws() {
        Reservation r = activeReservation(5);
        r.setRealStartTime(PAST);
        when(reservationDao.selectByPrimaryKey(100)).thenReturn(r);
        when(reservationDao.transitionWithEnd(eq(100), eq(5), eq(6), any(Date.class))).thenReturn(0);

        assertThrows(ReservationConflictException.class, () -> service.checkout(100, 1));
        verify(seatDao, never()).tryUpdateStatus(anyInt(), anyInt(), anyInt());
    }

    @Test
    void checkout_notCheckedIn_rejected() {
        when(reservationDao.selectByPrimaryKey(100)).thenReturn(activeReservation(1));
        Result result = service.checkout(100, 1);
        assertTrue(result.getMsg().contains("Only checked-in"));
    }

    // ---------- 取消 ----------

    @Test
    void cancel_success_usesConditionalTransitionAndReleasesSeat() {
        when(reservationDao.selectByPrimaryKey(100)).thenReturn(activeReservation(1));
        when(reservationDao.transition(100, 1, 4)).thenReturn(1);
        when(seatDao.tryUpdateStatus(7, 1, 0)).thenReturn(1);

        Result result = service.cancel(100, 1);

        assertEquals("Reservation cancelled successfully.", result.getData());
        verify(seatDao).tryUpdateStatus(7, 1, 0);
    }

    @Test
    void cancel_conflict_throws() {
        when(reservationDao.selectByPrimaryKey(100)).thenReturn(activeReservation(1));
        when(reservationDao.transition(100, 1, 4)).thenReturn(0); // 同时有别的请求在签到

        assertThrows(ReservationConflictException.class, () -> service.cancel(100, 1));
        verify(seatDao, never()).tryUpdateStatus(anyInt(), anyInt(), anyInt());
    }

    @Test
    void cancel_timedOutReservation_rejected() {
        Reservation r = activeReservation(1);
        r.setTimeoutAt(PAST); // 已过签到时限：只能被结算
        when(reservationDao.selectByPrimaryKey(100)).thenReturn(r);

        Result result = service.cancel(100, 1);

        assertTrue(result.getMsg().contains("无法取消"), result.getMsg());
        verify(reservationDao, never()).transition(anyInt(), anyInt(), anyInt());
    }

    @Test
    void cancel_other_users_reservation_denied() {
        when(reservationDao.selectByPrimaryKey(100)).thenReturn(activeReservation(1)); // 属于 userId=1
        Result result = service.cancel(100, 2);
        assertEquals("-1", result.getCode());
        assertTrue(result.getMsg().contains("无权操作他人的预约"));
        verify(reservationDao, never()).transition(anyInt(), anyInt(), anyInt());
    }

    // ---------- 读路径的惰性结算（经 getCurrentReservation 触发） ----------

    @Test
    void current_ended_settlesAsCompleted() {
        Reservation r = activeReservation(5);
        r.setEndTime(PAST); // 已签到、时段结束（用户离线未退座）
        when(reservationDao.findCurrentByUserId(1)).thenReturn(r);

        Result result = service.getCurrentReservation(1);

        assertEquals("reservation_ended", result.getMsg());
        verify(settler).settle(r, ReservationStatus.COMPLETED, "预约时段已结束，系统自动退座");
    }

    @Test
    void current_timeout_settlesAsTimeout() {
        Reservation r = activeReservation(1);
        r.setTimeoutAt(PAST); // 未签到超时（endTime 仍在未来）
        when(reservationDao.findCurrentByUserId(1)).thenReturn(r);

        Result result = service.getCurrentReservation(1);

        assertEquals("reservation_timeout", result.getMsg());
        verify(settler).settle(r, ReservationStatus.TIMEOUT, "超时未签到，系统自动取消");
    }

    @Test
    void current_endedWithoutCheckin_settlesAsTimeoutNotCompleted() {
        Reservation r = activeReservation(1); // 从未签到
        r.setEndTime(PAST);
        when(reservationDao.findCurrentByUserId(1)).thenReturn(r);

        Result result = service.getCurrentReservation(1);

        assertEquals("reservation_ended", result.getMsg());
        verify(settler).settle(r, ReservationStatus.TIMEOUT, "预约时段已结束，系统自动取消");
    }

    @Test
    void current_settleConflict_isTreatedAsAlreadySettled() {
        Reservation r = activeReservation(5);
        r.setEndTime(PAST);
        when(reservationDao.findCurrentByUserId(1)).thenReturn(r);
        doThrow(new ReservationConflictException("x")).when(settler).settle(any(), any(), anyString());

        Result result = service.getCurrentReservation(1);

        assertEquals("reservation_ended", result.getMsg(), "另一个请求刚结算过：照常返回'不再有效'，不把错误抛给用户");
    }

    @Test
    void current_alreadyCheckedOut() {
        Reservation r = activeReservation(6);
        r.setRealEndTime(PAST);
        when(reservationDao.findCurrentByUserId(1)).thenReturn(r);
        Result result = service.getCurrentReservation(1);
        assertEquals("reservation_checked_out", result.getMsg());
        verifyNoInteractions(settler, seatDao);
    }

    @Test
    void current_valid_returnsReservation() {
        when(reservationDao.findCurrentByUserId(1)).thenReturn(activeReservation(5));
        Result result = service.getCurrentReservation(1);
        assertEquals("0", result.getCode());
        assertEquals(100, ((Reservation) result.getData()).getId());
        verifyNoInteractions(settler);
    }

    // ---------- 定时结算 ----------

    @Test
    void scheduled_settlesEachIndependently() {
        Reservation first = activeReservation(1);
        first.setId(101);
        first.setTimeoutAt(PAST);
        Reservation second = activeReservation(1);
        second.setId(102);
        second.setTimeoutAt(PAST);
        when(reservationDao.findTimeoutReservations(any(Date.class))).thenReturn(List.of(first, second));
        when(reservationDao.findExpiredCheckedIn(any(Date.class))).thenReturn(List.of());
        // 第一条被并发请求抢先结算：不应该影响第二条
        doThrow(new ReservationConflictException("x")).when(settler).settle(eq(first), any(), anyString());

        service.checkTimeoutReservations();

        verify(settler).settle(eq(first), eq(ReservationStatus.TIMEOUT), anyString());
        verify(settler).settle(eq(second), eq(ReservationStatus.TIMEOUT), anyString());
    }
}
