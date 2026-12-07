package com.example.service.impl;

import com.example.common.Result;
import com.example.dao.ReservationDao;
import com.example.dao.SeatDao;
import com.example.entity.Params;
import com.example.entity.Reservation;
import com.example.entity.ReservationStatus;
import com.example.entity.Seat;
import com.example.entity.SeatStatus;
import com.example.exception.ReservationConflictException;
import com.example.service.ReservationService;
import com.example.service.ReservationSettler;
import com.github.pagehelper.PageHelper;
import com.github.pagehelper.PageInfo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Date;
import java.util.List;

/**
 * 预约服务。
 *
 * 写路径的三条规矩：
 * 1. 每一次状态迁移都带"迁移前状态"的条件，影响行数为 0 就整体失败（并发下不覆盖别人的结果）；
 * 2. 结算（预约状态 + 座位释放）统一走 {@link ReservationSettler}，在同一个事务里；
 * 3. 时段由服务端约束，签到时限由服务端计算。
 */
@Service
public class ReservationServiceImpl implements ReservationService {

    private static final Logger log = LoggerFactory.getLogger(ReservationServiceImpl.class);

    /** 单次预约时长：最短 10 分钟，最长 12 小时 */
    static final long MIN_DURATION_MS = 10 * 60_000L;
    static final long MAX_DURATION_MS = 12 * 3600_000L;
    /** 开始时间最多提前 12 小时预约 */
    static final long MAX_START_AHEAD_MS = 12 * 3600_000L;
    /** 开始时间允许比"现在"早 2 分钟：页面停留、客户端与服务端时钟差 */
    static final long START_TOLERANCE_MS = 2 * 60_000L;
    /** 签到时限：开始时间后 30 分钟 */
    static final long CHECKIN_WINDOW_MS = 30 * 60_000L;

    private static final String CONFLICT = "预约状态已变化，请刷新后重试";

    @Autowired
    private ReservationDao reservationDao;

    @Autowired
    private SeatDao seatDao;

    @Autowired
    private ReservationSettler settler;

    /**
     * 判断预约是否仍然有效；需要时（autoSettle）顺带把它结算掉。
     * 终态保证：任何预约最终必达 COMPLETED/TIMEOUT/CANCELLED/ADMIN_RELEASED，
     * 用户离线未退座由定时任务兜底（checkTimeoutReservations）。
     *
     * @return null 表示预约仍然有效，否则返回只带状态说明的 Result
     */
    private Result validateReservation(Reservation reservation, boolean autoSettle) {
        if (reservation == null) {
            return state("no_reservation");
        }
        Date now = new Date();
        ReservationStatus status = ReservationStatus.fromCode(reservation.getStatus());
        if (!status.isActive()) {
            return state(reservation.getRealEndTime() != null ? "reservation_checked_out" : "reservation_ended");
        }
        boolean ended = reservation.getEndTime() != null && now.after(reservation.getEndTime());
        boolean timeout = status == ReservationStatus.SUCCESS
                && reservation.getTimeoutAt() != null && now.after(reservation.getTimeoutAt());
        if (!ended && !timeout) {
            return null;
        }
        if (autoSettle) {
            try {
                if (status == ReservationStatus.CHECKED_IN) {
                    settler.settle(reservation, ReservationStatus.COMPLETED, "预约时段已结束，系统自动退座");
                } else {
                    // 从未签到的预约，不论是因为时段结束还是超过签到时限，都按"超时"结算
                    settler.settle(reservation, ReservationStatus.TIMEOUT,
                            ended ? "预约时段已结束，系统自动取消" : "超时未签到，系统自动取消");
                }
            } catch (ReservationConflictException e) {
                // 另一个请求刚刚已经把它结算了：这里照常返回"不再有效"即可
                log.info("预约 {} 已被其他请求结算", reservation.getId());
            }
        }
        return state(ended ? "reservation_ended" : "reservation_timeout");
    }

    private static Result state(String msg) {
        Result result = Result.success();
        result.setMsg(msg);
        result.setData(null);
        return result;
    }

    /**
     * 时段规则。约束的是"范围"而不是"取值"：客户端可以约今天稍后的时段（座位预约页有开始时间选择器），
     * 但不能把座位占成"永久"——单次最长 12 小时、开始时间最多提前 12 小时。
     *
     * @return null 表示通过；否则返回要回给用户的错误
     */
    private Result applyTimeRules(Reservation reservation) {
        Date now = new Date();
        Date start = reservation.getStartTime() == null ? now : reservation.getStartTime();
        Date end = reservation.getEndTime();
        if (start.getTime() < now.getTime() - START_TOLERANCE_MS) {
            return Result.error("预约开始时间不能早于当前时间，请重新选择");
        }
        if (start.getTime() > now.getTime() + MAX_START_AHEAD_MS) {
            return Result.error("最多可以预约 12 小时以内的时段");
        }
        if (end == null) {
            return Result.error("请选择预约结束时间");
        }
        long duration = end.getTime() - start.getTime();
        if (duration < MIN_DURATION_MS) {
            return Result.error("预约时长至少 10 分钟");
        }
        if (duration > MAX_DURATION_MS) {
            return Result.error("单次预约最长 12 小时");
        }
        reservation.setStartTime(start);
        return null;
    }

    @Override
    @Transactional
    public Result reserve(Reservation reservation) {
        // 已有活跃预约：先把已经过期的那条结算掉，再判断
        Reservation currentReservation = reservationDao.findCurrentByUserId(reservation.getUserId());
        if (validateReservation(currentReservation, true) == null) {
            return Result.error("最多只能预约一个座位.");
        }
        Result timeError = applyTimeRules(reservation);
        if (timeError != null) {
            return timeError;
        }

        // Check if the seat exists
        Seat seat = seatDao.selectByPrimaryKey(reservation.getSeatId());
        if (seat == null) {
            return Result.error("The seat does not exist.");
        }

        // 并发抢占：条件更新（WHERE status=AVAILABLE），两个并发请求只有一个能成功
        int grabbed = seatDao.tryUpdateStatus(seat.getId(), SeatStatus.AVAILABLE.getCode(), SeatStatus.RESERVED.getCode());
        if (grabbed == 0) {
            return Result.error("手慢了，该座位刚被别人约走");
        }

        // 插入预约记录（失败则整个事务回滚，座位状态一并回退）
        reservation.setStatus(ReservationStatus.SUCCESS.getCode());
        reservation.setTimeoutAt(new Date(reservation.getStartTime().getTime() + CHECKIN_WINDOW_MS));
        reservationDao.insert(reservation);

        Result result = Result.success();
        result.setMsg("Reservation created successfully.");
        result.setData(reservation.getId());
        return result;
    }

    @Override
    @Transactional
    public Result cancel(Integer reservationId, Integer userId) {
        Reservation reservation = reservationDao.selectByPrimaryKey(reservationId);
        if (reservation == null) {
            return Result.error("预约记录未找到.");
        }
        // 归属校验（access-control）：仅本人可操作
        if (userId != null && !reservation.getUserId().equals(userId)) {
            log.warn("用户 {} 尝试取消他人预约 {} 被拒绝", userId, reservationId);
            return Result.error("无权操作他人的预约");
        }
        if (reservation.getStatus() != ReservationStatus.SUCCESS.getCode()) {
            return Result.error("只有当前活跃预约才能被取消.");
        }
        // 已超时或时段已结束的预约只能被结算，不能再取消（否则会和定时结算抢状态）
        if (validateReservation(reservation, false) != null) {
            return Result.error("预约已超时或已结束，无法取消（系统会自动释放座位）");
        }

        int changed = reservationDao.transition(reservationId,
                ReservationStatus.SUCCESS.getCode(), ReservationStatus.CANCELLED.getCode());
        if (changed == 0) {
            throw new ReservationConflictException(CONFLICT);
        }
        // 条件释放（仅当座位仍为 RESERVED）
        seatDao.tryUpdateStatus(reservation.getSeatId(), SeatStatus.RESERVED.getCode(), SeatStatus.AVAILABLE.getCode());

        return Result.success("Reservation cancelled successfully.");
    }

    @Override
    @Transactional
    public Result checkIn(Integer reservationId, Integer userId) {
        Reservation reservation = reservationDao.selectByPrimaryKey(reservationId);
        if (reservation == null) {
            return Result.error("Reservation not found.");
        }
        // 归属校验（access-control）：仅本人可操作
        if (userId != null && !reservation.getUserId().equals(userId)) {
            log.warn("用户 {} 尝试签到他人预约 {} 被拒绝", userId, reservationId);
            return Result.error("无权操作他人的预约");
        }

        Result validationResult = validateReservation(reservation, false);
        if (validationResult != null) {
            return Result.error("预约失效无法签到：" + validationResult.getMsg());
        }
        if (reservation.getStatus() != ReservationStatus.SUCCESS.getCode()) {
            return Result.error("Only active reservations can be checked in.");
        }

        int changed = reservationDao.transitionWithStart(reservationId,
                ReservationStatus.SUCCESS.getCode(), ReservationStatus.CHECKED_IN.getCode(), new Date());
        if (changed == 0) {
            throw new ReservationConflictException(CONFLICT);
        }

        // 条件更新：RESERVED → IN_USE
        int updated = seatDao.tryUpdateStatus(reservation.getSeatId(), SeatStatus.RESERVED.getCode(), SeatStatus.IN_USE.getCode());
        if (updated == 0) {
            log.warn("签到成功但座位 {} 状态非 RESERVED（可能被管理员禁用），预约保持有效", reservation.getSeatId());
        }

        return Result.success("Check-in successful.");
    }

    @Override
    @Transactional
    public Result checkout(Integer reservationId, Integer userId) {
        Reservation reservation = reservationDao.selectByPrimaryKey(reservationId);
        if (reservation == null) {
            return Result.error("Reservation not found.");
        }
        // 归属校验（access-control）：仅本人可操作
        if (userId != null && !reservation.getUserId().equals(userId)) {
            log.warn("用户 {} 尝试退座他人预约 {} 被拒绝", userId, reservationId);
            return Result.error("无权操作他人的预约");
        }

        if (reservation.getStatus() != ReservationStatus.CHECKED_IN.getCode() ||
                reservation.getRealStartTime() == null) {
            return Result.error("Only checked-in reservations can be checked out.");
        }

        int changed = reservationDao.transitionWithEnd(reservationId,
                ReservationStatus.CHECKED_IN.getCode(), ReservationStatus.COMPLETED.getCode(), new Date());
        if (changed == 0) {
            throw new ReservationConflictException(CONFLICT);
        }

        // 条件释放：仅当座位仍为 IN_USE
        seatDao.tryUpdateStatus(reservation.getSeatId(), SeatStatus.IN_USE.getCode(), SeatStatus.AVAILABLE.getCode());

        return Result.success("Check-out successful.");
    }

    @Override
    public boolean hasValidReservation(Integer userId) {
        return validateReservation(reservationDao.findCurrentByUserId(userId), false) == null;
    }

    @Override
    public Result getCurrentReservation(Integer userId) {
        Reservation reservation = reservationDao.findCurrentByUserId(userId);

        Result validationResult = validateReservation(reservation, true);
        if (validationResult != null) {
            return validationResult;
        }

        return Result.success(reservation);
    }

    @Override
    public PageInfo<Reservation> getReservationHistory(Integer userId, Integer page, Integer size, Integer status) {
        PageHelper.startPage(page, size);
        List<Reservation> reservations;

        if (status != null) {
            reservations = reservationDao.findHistoryByUserIdAndStatus(userId, status);
        } else {
            reservations = reservationDao.findHistoryByUserId(userId);
        }

        return new PageInfo<>(reservations);
    }

    /**
     * 兜底回收（每 60 秒）：保证所有预约最终到达终态。
     * ① 未签到超时 → TIMEOUT + 释放座位
     * ② 已签到但预约时段结束（用户离线未退座）→ 自动退座 COMPLETED + 释放座位
     *
     * 逐条调用结算器：每条一个小事务，某一条失败不影响其它条。
     */
    @Override
    @Scheduled(fixedRate = 60000)
    public void checkTimeoutReservations() {
        Date now = new Date();

        List<Reservation> timeoutReservations = reservationDao.findTimeoutReservations(now);
        for (Reservation reservation : timeoutReservations) {
            settleQuietly(reservation, ReservationStatus.TIMEOUT, "超时未签到，系统自动取消");
        }

        List<Reservation> expiredCheckedIn = reservationDao.findExpiredCheckedIn(now);
        for (Reservation reservation : expiredCheckedIn) {
            settleQuietly(reservation, ReservationStatus.COMPLETED, "预约时段已结束，系统自动退座");
        }

        int total = timeoutReservations.size() + expiredCheckedIn.size();
        if (total > 0) {
            log.info("定时结算完成：未签到超时 {} 条，到期自动退座 {} 条",
                    timeoutReservations.size(), expiredCheckedIn.size());
        }
    }

    private void settleQuietly(Reservation reservation, ReservationStatus target, String reason) {
        try {
            settler.settle(reservation, target, reason);
        } catch (ReservationConflictException e) {
            log.info("预约 {} 已被其他请求结算，跳过", reservation.getId());
        } catch (Exception e) {
            log.error("定时结算预约 {} 失败", reservation.getId(), e);
        }
    }

    @Override
    @Transactional
    public Result checkTimeout(Integer reservationId) {
        Reservation reservation = reservationDao.selectByPrimaryKey(reservationId);

        Result validationResult = validateReservation(reservation, true);
        if (validationResult != null && "reservation_timeout".equals(validationResult.getMsg())) {
            return Result.success("The reservation has timed out.");
        }

        return Result.success("The reservation has not timed out.");
    }

    @Override
    public PageInfo<Reservation> findBySearch(Params params, Integer page, Integer size) {
        PageHelper.startPage(page, size);
        List<Reservation> reservations = reservationDao.findBySearch(params);
        return new PageInfo<>(reservations);
    }
}
