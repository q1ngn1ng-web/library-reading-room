package com.example.it;

import com.example.entity.Seat;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * 只给"往返断言工具自检"用的探针：一条手写的 select *，不经过应用里的任何配置。
 * 用它来证明：开关关掉时，工具确实能报出没映射上的字段名。
 */
public interface SeatProbe {

    @Select("select * from seat where id = #{id}")
    Seat byId(@Param("id") Integer id);
}
