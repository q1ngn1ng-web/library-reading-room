package com.example.exception;

/**
 * 并发冲突：操作依赖的"迁移前状态"已经被别的请求改掉了。
 * 抛出时整个事务回滚，对用户表现为"请刷新后重试"——宁可报错，也不能静默覆盖别人的结果。
 */
public class ReservationConflictException extends CustomException {

    public ReservationConflictException(String message) {
        super(message);
    }
}
