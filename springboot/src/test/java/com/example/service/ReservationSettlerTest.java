package com.example.service;

import com.example.dao.ReservationDao;
import com.example.dao.SeatDao;
import com.example.entity.Reservation;
import com.example.entity.ReservationStatus;
import com.example.exception.ReservationConflictException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.Date;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 结算器：预约状态与座位释放的顺序、并发冲突、通知时机。
 */
@ExtendWith(MockitoExtension.class)
class ReservationSettlerTest {

    @Mock
    private ReservationDao reservationDao;

    @Mock
    private SeatDao seatDao;

    @Mock
    private ReservationNotifier notifier;

    @InjectMocks
    private ReservationSettler settler;

    @AfterEach
    void clearSynchronization() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    private Reservation reservation(int status) {
        Reservation r = new Reservation();
        r.setId(100);
        r.setUserId(1);
        r.setSeatId(7);
        r.setStatus(status);
        return r;
    }

    @Test
    void completed_updatesReservationThenReleasesInUseSeat() {
        Reservation r = reservation(5);
        when(reservationDao.transitionWithEnd(eq(100), eq(5), eq(6), any(Date.class))).thenReturn(1);
        when(seatDao.tryUpdateStatus(7, 2, 0)).thenReturn(1);

        settler.settle(r, ReservationStatus.COMPLETED, "时段结束");

        verify(reservationDao).transitionWithEnd(eq(100), eq(5), eq(6), any(Date.class));
        verify(seatDao).tryUpdateStatus(7, 2, 0);
        verify(notifier).settled(r, ReservationStatus.COMPLETED, "时段结束");
    }

    @Test
    void timeout_releasesReservedSeat() {
        Reservation r = reservation(1);
        when(reservationDao.transition(100, 1, 3)).thenReturn(1);
        when(seatDao.tryUpdateStatus(7, 1, 0)).thenReturn(1);

        settler.settle(r, ReservationStatus.TIMEOUT, "超时未签到");

        verify(reservationDao).transition(100, 1, 3);
        verify(seatDao).tryUpdateStatus(7, 1, 0);
    }

    @Test
    void adminRelease_acceptsBothActiveStates() {
        Reservation r = reservation(1);
        when(reservationDao.releaseActive(100, 7)).thenReturn(1);
        when(seatDao.tryUpdateStatus(7, 1, 0)).thenReturn(1);

        settler.settle(r, ReservationStatus.ADMIN_RELEASED, "楼层禁用");

        verify(reservationDao).releaseActive(100, 7);
        verify(seatDao).tryUpdateStatus(7, 1, 0);
    }

    @Test
    void zeroRowsMeansSomeoneElseWon_nothingElseIsTouched() {
        Reservation r = reservation(5);
        when(reservationDao.transitionWithEnd(eq(100), eq(5), eq(6), any(Date.class))).thenReturn(0);

        assertThrows(ReservationConflictException.class,
                () -> settler.settle(r, ReservationStatus.COMPLETED, "时段结束"));

        verify(seatDao, never()).tryUpdateStatus(anyInt(), anyInt(), anyInt());
        verifyNoInteractions(notifier);
    }

    @Test
    void illegalTransition_isRejectedBeforeTouchingDatabase() {
        Reservation cancelled = reservation(4);

        assertThrows(ReservationConflictException.class,
                () -> settler.settle(cancelled, ReservationStatus.COMPLETED, "时段结束"));

        verifyNoInteractions(reservationDao, seatDao, notifier);
    }

    @Test
    void seatAlreadyChangedByAdmin_stillSettlesReservation() {
        Reservation r = reservation(5);
        when(reservationDao.transitionWithEnd(eq(100), eq(5), eq(6), any(Date.class))).thenReturn(1);
        when(seatDao.tryUpdateStatus(7, 2, 0)).thenReturn(0); // 座位已被管理员禁用：不覆盖

        settler.settle(r, ReservationStatus.COMPLETED, "时段结束");

        verify(notifier).settled(r, ReservationStatus.COMPLETED, "时段结束");
    }

    @Test
    void notificationWaitsForCommit_andIsNeverSentOnRollback() {
        Reservation r = reservation(5);
        when(reservationDao.transitionWithEnd(eq(100), eq(5), eq(6), any(Date.class))).thenReturn(1);
        when(seatDao.tryUpdateStatus(7, 2, 0)).thenReturn(1);
        TransactionSynchronizationManager.initSynchronization();

        settler.settle(r, ReservationStatus.COMPLETED, "时段结束");

        List<TransactionSynchronization> synchronizations = TransactionSynchronizationManager.getSynchronizations();
        verifyNoInteractions(notifier); // 事务还没提交：不发

        // 模拟提交
        synchronizations.forEach(TransactionSynchronization::afterCommit);
        verify(notifier).settled(r, ReservationStatus.COMPLETED, "时段结束");
    }

    @Test
    void rollbackSendsNothing() {
        Reservation r = reservation(5);
        when(reservationDao.transitionWithEnd(eq(100), eq(5), eq(6), any(Date.class))).thenReturn(1);
        when(seatDao.tryUpdateStatus(7, 2, 0)).thenReturn(1);
        TransactionSynchronizationManager.initSynchronization();

        settler.settle(r, ReservationStatus.COMPLETED, "时段结束");
        // 事务回滚：afterCommit 不会被调用

        verifyNoInteractions(notifier);
    }
}
