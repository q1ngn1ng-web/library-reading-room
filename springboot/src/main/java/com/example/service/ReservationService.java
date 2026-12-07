package com.example.service;

import com.example.common.Result;
import com.example.entity.Params;
import com.example.entity.Reservation;
import com.github.pagehelper.PageInfo;

public interface ReservationService {

    /**
     * Create a new reservation
     *
     * @param reservation Reservation object
     * @return Reservation result with ID
     */
    Result reserve(Reservation reservation);

    /**
     * Cancel a reservation
     *
     * @param reservationId Reservation ID
     * @return Result of operation
     */
    Result cancel(Integer reservationId, Integer userId);

    /**
     * Check in for a reservation
     *
     * @param reservationId Reservation ID
     * @return Result of operation
     */
    Result checkIn(Integer reservationId, Integer userId);

    /**
     * Check out from a reservation
     *
     * @param reservationId Reservation ID
     * @return Result of operation
     */
    Result checkout(Integer reservationId, Integer userId);

    /**
     * Get current reservation for a user
     *
     * @param userId User ID
     * @return Current active reservation or null
     */
    Result getCurrentReservation(Integer userId);

    /**
     * Get reservation history for a user
     *
     * @param userId User ID
     * @param page   Page number
     * @param size   Page size
     * @param status Filter by status (optional)
     * @return Paged reservation history
     */
    PageInfo<Reservation> getReservationHistory(Integer userId, Integer page, Integer size, Integer status);

    /**
     * 只读判定：用户当前是否持有有效预约（已预约未超时，或已签到且时段未结束）。
     * 聊天室准入与定时踢人用它，保证与预约接口的结论一致。不触发结算。
     */
    boolean hasValidReservation(Integer userId);

    /**
     * Check for timeout reservations and update their status
     */
    void checkTimeoutReservations();

    /**
     * Check if a specific reservation has timed out
     *
     * @param reservationId Reservation ID
     * @return Result of operation
     */
    Result checkTimeout(Integer reservationId);

    /**
     * Find reservations by search criteria
     *
     * @param params Search parameters
     * @param page   Page number
     * @param size   Page size
     * @return Paged reservation results
     */
    PageInfo<Reservation> findBySearch(Params params, Integer page, Integer size);
}