package com.example.dao;

import com.example.entity.Params;
import com.example.entity.Reservation;
import com.example.entity.Seat;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import org.springframework.stereotype.Repository;
import tk.mybatis.mapper.common.Mapper;

import java.util.Date;
import java.util.List;

@Repository
public interface ReservationDao extends Mapper<Reservation> {

    @Select("select id, user_id as userId, seat_id as seatId, start_time as startTime, " +
            "end_time as endTime, timeout_at as timeoutAt, real_start_time as realStartTime, " +
            "real_end_time as realEndTime, status " +
            "from reservation where user_id = #{userId} and status in (1, 5) " +
            "order by id desc limit 1")
    Reservation findCurrentByUserId(@Param("userId") Integer userId);

    @Select("select id, user_id as userId, seat_id as seatId, start_time as startTime, " +
            "end_time as endTime, timeout_at as timeoutAt, real_start_time as realStartTime, " +
            "real_end_time as realEndTime, status " +
            "from reservation where user_id = #{userId} order by start_time desc")
    List<Reservation> findHistoryByUserId(@Param("userId") Integer userId);

    @Select("select id, user_id as userId, seat_id as seatId, start_time as startTime, " +
            "end_time as endTime, timeout_at as timeoutAt, real_start_time as realStartTime, " +
            "real_end_time as realEndTime, status " +
            "from reservation where user_id = #{userId} and status = #{status} order by start_time desc")
    List<Reservation> findHistoryByUserIdAndStatus(@Param("userId") Integer userId, @Param("status") Integer status);

    // 以下自定义查询必须显式别名列名（项目未开启驼峰映射，select * 会导致实体字段为 null）

    @Select("select id, user_id as userId, seat_id as seatId, start_time as startTime, " +
            "end_time as endTime, timeout_at as timeoutAt, real_start_time as realStartTime, " +
            "real_end_time as realEndTime, status " +
            "from reservation where status = 1 and timeout_at < #{now}")
    List<Reservation> findTimeoutReservations(@Param("now") Date now);

    /**
     * 已签到但预约时段已结束的预约（用于定时自动结算：用户离线未退座的兜底）
     */
    @Select("select id, user_id as userId, seat_id as seatId, start_time as startTime, " +
            "end_time as endTime, timeout_at as timeoutAt, real_start_time as realStartTime, " +
            "real_end_time as realEndTime, status " +
            "from reservation where status = 5 and end_time < #{now}")
    List<Reservation> findExpiredCheckedIn(@Param("now") Date now);

    /**
     * 某房间（楼层）的全部活跃预约（整层禁用时作废用）
     */
    @Select("select r.id, r.user_id as userId, r.seat_id as seatId, r.start_time as startTime, " +
            "r.end_time as endTime, r.timeout_at as timeoutAt, r.real_start_time as realStartTime, " +
            "r.real_end_time as realEndTime, r.status " +
            "from reservation r join seat s on r.seat_id = s.id " +
            "where s.room_id = #{roomId} and r.status in (1, 5)")
    List<Reservation> findActiveByRoomId(@Param("roomId") Integer roomId);

    // ---- 状态迁移：全部带"迁移前状态"的条件，返回影响行数 ----
    // 影响行数为 0 表示前置状态已不匹配（有别的请求抢先改了），调用方必须当作失败处理。

    /** 通用迁移：from → to，例如 取消(1→4)、超时(1→3) */
    @Update("update reservation set status = #{to} where id = #{id} and status = #{from}")
    int transition(@Param("id") Integer id, @Param("from") int from, @Param("to") int to);

    /** 签到：1 → 5，同时写入实际开始时间 */
    @Update("update reservation set status = #{to}, real_start_time = #{realStartTime} where id = #{id} and status = #{from}")
    int transitionWithStart(@Param("id") Integer id, @Param("from") int from, @Param("to") int to,
            @Param("realStartTime") Date realStartTime);

    /** 退座 / 到期结算：5 → 6，同时写入实际结束时间 */
    @Update("update reservation set status = #{to}, real_end_time = #{realEndTime} where id = #{id} and status = #{from}")
    int transitionWithEnd(@Param("id") Integer id, @Param("from") int from, @Param("to") int to,
            @Param("realEndTime") Date realEndTime);

    /** 管理员作废：已预约或已签到都可以（1、5 → 7） */
    @Update("update reservation set status = #{to} where id = #{id} and status in (1, 5)")
    int releaseActive(@Param("id") Integer id, @Param("to") int to);

    /** 某用户的全部活跃预约（删除用户前要先结束它们） */
    @Select("select id, user_id as userId, seat_id as seatId, start_time as startTime, " +
            "end_time as endTime, timeout_at as timeoutAt, real_start_time as realStartTime, " +
            "real_end_time as realEndTime, status " +
            "from reservation where user_id = #{userId} and status in (1, 5) order by id")
    List<Reservation> findActiveByUserId(@Param("userId") Integer userId);

    // ---- 一致性对账（只读）：不变量 = 座位处于占用态，当且仅当存在对应的活跃预约 ----

    /** 占用态却没有对应活跃预约的座位 */
    @Select("select s.id, s.user_id as userId, s.room_id as roomId, s.number, s.status, s.features from seat s " +
            "where s.status in (1, 2) and not exists " +
            "(select 1 from reservation r where r.seat_id = s.id and r.status in (1, 5))")
    List<Seat> findOccupiedSeatsWithoutReservation();

    /** 有活跃预约、但对应座位不是占用态的预约 */
    @Select("select r.id, r.user_id as userId, r.seat_id as seatId, r.start_time as startTime, " +
            "r.end_time as endTime, r.timeout_at as timeoutAt, real_start_time as realStartTime, " +
            "r.real_end_time as realEndTime, r.status " +
            "from reservation r join seat s on s.id = r.seat_id where r.status in (1, 5) and s.status not in (1, 2)")
    List<Reservation> findActiveReservationsWithoutOccupiedSeat();

    // Complex query defined in XML mapper
    List<Reservation> findBySearch(@Param("params") Params params);

    /**
     * 统计所有预约数量
     *
     * @return 预约总数
     */
    @Select("select count(*) from reservation")
    int countAll();

    /**
     * 统计当前活跃预约数量（已预约和使用中的）
     *
     * @return 活跃预约数量
     */
    @Select("select count(*) from reservation where status in (1, 5)")
    int countActiveReservations();

    /**
     * 统计指定日期的预约数量
     *
     * @param date 日期字符串，格式：yyyy-MM-dd
     * @return 当日预约数量
     */
    @Select("select count(*) from reservation where DATE(start_time) = #{date}")
    int countByDate(@Param("date") String date);
}