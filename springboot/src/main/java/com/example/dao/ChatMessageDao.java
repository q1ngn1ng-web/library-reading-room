package com.example.dao;

import com.example.entity.ChatMessage;
import org.apache.ibatis.annotations.Param;
import org.springframework.stereotype.Repository;
import tk.mybatis.mapper.common.Mapper;

import java.util.List;

@Repository
public interface ChatMessageDao extends Mapper<ChatMessage> {

    /**
     * 某房间的消息，按时间倒序分页。size 由调用方限制上限，SQL 这里不再兜底。
     */
    List<ChatMessage> findByRoomId(@Param("roomId") Integer roomId,
            @Param("page") Integer page,
            @Param("size") Integer size);
}
