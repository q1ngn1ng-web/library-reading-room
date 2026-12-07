package com.example.entity;

import java.util.Map;
import java.util.Set;

/**
 * 预约状态。
 *
 * 状态迁移不是任意的：只有 {@link #canTransitionTo} 允许的迁移才能发生，
 * 而且每一次迁移在数据库里都带"迁移前状态"的条件（见 ReservationDao）。
 * 两道防线的关系：这里管"允不允许这么变"，SQL 条件管"此刻还是不是那个状态"——
 * 前者挡住写错代码，后者挡住并发。
 */
public enum ReservationStatus {
    SUCCESS(1, "成功"),
    FAILED(2, "失败"),
    TIMEOUT(3, "超时"),
    CANCELLED(4, "取消"),
    CHECKED_IN(5, "已签到"),
    COMPLETED(6, "已完成"),
    ADMIN_RELEASED(7, "管理员作废");

    /** 允许的迁移。终态没有出边：预约一旦到达终态就不会再变 */
    private static final Map<ReservationStatus, Set<ReservationStatus>> TRANSITIONS = Map.of(
            SUCCESS, Set.of(CHECKED_IN, CANCELLED, TIMEOUT, ADMIN_RELEASED),
            CHECKED_IN, Set.of(COMPLETED, ADMIN_RELEASED));

    private final int code;
    private final String description;

    ReservationStatus(int code, String description) {
        this.code = code;
        this.description = description;
    }

    public int getCode() {
        return code;
    }

    public String getDescription() {
        return description;
    }

    public boolean canTransitionTo(ReservationStatus target) {
        return TRANSITIONS.getOrDefault(this, Set.of()).contains(target);
    }

    /** 活跃 = 还占着座位（已预约或已签到） */
    public boolean isActive() {
        return this == SUCCESS || this == CHECKED_IN;
    }

    public static ReservationStatus fromCode(int code) {
        for (ReservationStatus status : ReservationStatus.values()) {
            if (status.getCode() == code) {
                return status;
            }
        }
        throw new IllegalArgumentException("未知的预约状态: " + code);
    }
}
