package com.example.dao;

import com.example.entity.Seat;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import org.springframework.stereotype.Repository;
import tk.mybatis.mapper.common.Mapper;

import java.util.List;

@Repository
public interface SeatDao extends Mapper<Seat> {

    @Select("select * from seat where room_id = #{roomId}")
    List<Seat> findByRoomId(@Param("roomId") Integer roomId);

    @Select("select * from seat where room_id = #{roomId} and number = #{number} limit 1")
    Seat findByRoomIdAndNumber(@Param("roomId") Integer roomId, @Param("number") Integer number);

    @Select("select distinct room_id from seat order by room_id")
    List<Integer> findAllRooms();

    @Update("update seat set status = #{status} where id = #{id}")
    void updateSeatStatus(@Param("id") Integer id, @Param("status") Integer status);

    /**
     * 条件更新座位状态（乐观并发）：仅当前置状态匹配时才更新，返回影响行数。
     * 抢座/释放必须使用本方法，防止并发超卖与误覆盖管理员禁用态。
     */
    @Update("update seat set status = #{to} where id = #{id} and status = #{from}")
    int tryUpdateStatus(@Param("id") Integer id, @Param("from") Integer from, @Param("to") Integer to);

    @Update("update seat set status = #{status} where room_id = #{roomId}")
    void batchUpdateSeatStatus(@Param("roomId") Integer roomId, @Param("status") Integer status);

    /** 按属性查某层空座（features 逗号分隔存储，LIKE 匹配单个标记） */
    @Select("select * from seat where room_id = #{roomId} and status = 0 " +
            "and features like concat('%', #{feature}, '%') order by number limit 10")
    List<Seat> findByFeature(@Param("roomId") Integer roomId, @Param("feature") String feature);

    /** "安静座"：某层空座中，同排邻座（±1）与对面（±排宽）均非占用态的座位（拓扑规则，不依赖模型） */
    @Select("select s.* from seat s where s.room_id = #{roomId} and s.status = 0 " +
            "and not exists (select 1 from seat n where n.room_id = s.room_id and n.status in (1, 2) " +
            "and ((abs(n.number - s.number) = 1 and (n.number - 1) div #{w} = (s.number - 1) div #{w}) " +
            "or abs(n.number - s.number) = #{w})) " +
            "order by s.number limit 10")
    List<Seat> findQuietSeats(@Param("roomId") Integer roomId, @Param("w") int rowWidth);
}