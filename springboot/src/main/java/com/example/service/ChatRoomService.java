package com.example.service;

import com.example.dao.ChatRoomDao;
import com.example.entity.ChatRoom;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.annotation.Resource;
import java.util.List;

@Service
public class ChatRoomService {
    private static final Logger log = LoggerFactory.getLogger(ChatRoomService.class);

    @Resource
    private ChatRoomDao chatRoomDao;

    public ChatRoom createRoom(ChatRoom room) {
        room.setIsAvailable(true);
        room.setIsChat(true);
        room.setCurrentUser(0);
        chatRoomDao.insert(room);
        return room;
    }

    @Transactional
    public void updateRoomStatus(Integer roomId, Boolean status) {
        ChatRoom room = new ChatRoom();
        room.setId(roomId);
        room.setIsAvailable(status);
        chatRoomDao.updateByPrimaryKeySelective(room);
    }

    @Transactional
    public void updateRoomChatStatus(Integer roomId, Boolean chatStatus) {
        ChatRoom room = new ChatRoom();
        room.setId(roomId);
        room.setIsChat(chatStatus);
        chatRoomDao.updateByPrimaryKeySelective(room);
    }

    public List<ChatRoom> findAll() {
        return chatRoomDao.selectAll();
    }

    public ChatRoom findById(Integer id) {
        return chatRoomDao.selectByPrimaryKey(id);
    }

    @Transactional
    public void deleteRoom(Integer id) {
        chatRoomDao.deleteByPrimaryKey(id);
    }
}