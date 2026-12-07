package com.example.service;

import com.example.dao.ChatMessageDao;
import com.example.dto.ChatMessageView;
import com.example.entity.ChatMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import javax.annotation.Resource;
import java.util.List;
import java.util.stream.Collectors;

@Service
public class ChatMessageService {

    private static final Logger log = LoggerFactory.getLogger(ChatMessageService.class);

    /** 历史消息单次返回的默认条数与上限 */
    public static final int DEFAULT_LIMIT = 20;
    public static final int MAX_LIMIT = 100;

    @Resource
    private ChatMessageDao chatMessageDao;

    // 添加消息
    public ChatMessage add(ChatMessage chat) {
        try {
            // 保存消息到数据库
            chatMessageDao.insertSelective(chat);
            return chat;
        } catch (Exception e) {
            log.error("添加聊天消息失败: {}", e.getMessage(), e);
            return chat;
        }
    }

    // 删除消息
    public void delete(Integer id) {
        chatMessageDao.deleteByPrimaryKey(id);
    }

    /**
     * 某房间的历史消息（按时间倒序分页）。条数被限制在 [1, MAX_LIMIT]，匿名消息不带身份。
     */
    public List<ChatMessageView> getRoomMessages(Integer roomId, Integer offset, Integer limit) {
        int from = offset == null || offset < 0 ? 0 : offset;
        int size = limit == null ? DEFAULT_LIMIT : Math.max(1, Math.min(limit, MAX_LIMIT));
        return chatMessageDao.findByRoomId(roomId, from, size).stream()
                .map(ChatMessageView::of)
                .collect(Collectors.toList());
    }
}
