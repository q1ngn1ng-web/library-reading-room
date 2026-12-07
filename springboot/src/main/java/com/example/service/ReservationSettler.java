package com.example.service;

import com.example.dao.ReservationDao;
import com.example.dao.SeatDao;
import com.example.entity.Reservation;
import com.example.entity.ReservationStatus;
import com.example.entity.SeatStatus;
import com.example.exception.ReservationConflictException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.Date;

/**
 * 预约结算器：把一条预约推进到终态，并释放它的座位。
 *
 * 为什么要单独一个 Bean：
 * 1. 事务。结算 = 预约状态变更 + 座位释放，两步必须同生共死。事务边界放在一个公开方法上，
 *    读路径的惰性结算、定时任务、整层禁用、删用户都经它调用——跨 Bean 调用才会经过事务代理，
 *    自己调自己的 @Transactional 方法不生效。
 * 2. 顺序。预约状态是"因"，座位状态是"果"。因带前置条件、果在同一事务，
 *    就不可能出现"预约已取消而座位还在使用中"。
 * 3. 通知时机。推送放在事务提交之后：一旦回滚，用户不该收到一条关于"没有发生的状态"的通知。
 */
@Service
public class ReservationSettler {

    private static final Logger log = LoggerFactory.getLogger(ReservationSettler.class);

    private static final String CONFLICT = "预约状态已变化，请刷新后重试";

    private final ReservationDao reservationDao;
    private final SeatDao seatDao;
    private final ReservationNotifier notifier;

    public ReservationSettler(ReservationDao reservationDao, SeatDao seatDao, ReservationNotifier notifier) {
        this.reservationDao = reservationDao;
        this.seatDao = seatDao;
        this.notifier = notifier;
    }

    /**
     * @param reservation 迁移前的预约（其中的状态就是前置条件）
     * @param target      终态：COMPLETED / TIMEOUT / ADMIN_RELEASED
     * @param reason      通知给用户的说明
     * @throws ReservationConflictException 迁移不允许，或前置状态已不匹配（并发下被别的请求先改了）
     */
    @Transactional
    public void settle(Reservation reservation, ReservationStatus target, String reason) {
        ReservationStatus from = ReservationStatus.fromCode(reservation.getStatus());
        if (!from.canTransitionTo(target)) {
            throw new ReservationConflictException(CONFLICT);
        }
        int changed;
        if (target == ReservationStatus.COMPLETED) {
            changed = reservationDao.transitionWithEnd(reservation.getId(), from.getCode(), target.getCode(), new Date());
        } else if (target == ReservationStatus.ADMIN_RELEASED) {
            changed = reservationDao.releaseActive(reservation.getId(), target.getCode());
        } else {
            changed = reservationDao.transition(reservation.getId(), from.getCode(), target.getCode());
        }
        // 影响行数为 0 = 前置状态已经不匹配：有别的请求抢先改了状态
        if (changed == 0) {
            throw new ReservationConflictException(CONFLICT);
        }

        int expectedSeatStatus = from == ReservationStatus.CHECKED_IN
                ? SeatStatus.IN_USE.getCode() : SeatStatus.RESERVED.getCode();
        int released = seatDao.tryUpdateStatus(reservation.getSeatId(), expectedSeatStatus, SeatStatus.AVAILABLE.getCode());
        if (released == 0) {
            log.info("预约 {} 结算时座位 {} 已不是预期状态（可能被管理员禁用），跳过释放", reservation.getId(), reservation.getSeatId());
        }
        notifyAfterCommit(reservation, target, reason);
    }

    private void notifyAfterCommit(Reservation reservation, ReservationStatus target, String reason) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            notifier.settled(reservation, target, reason);
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                notifier.settled(reservation, target, reason);
            }
        });
    }
}
