package com.example.service;

import com.example.dao.ChatMessageDao;
import com.example.dto.ChatMessageView;
import com.example.entity.ChatMessage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** 历史消息读取：匿名消息不带身份、条数有上限 */
@ExtendWith(MockitoExtension.class)
class ChatMessageServiceTest {

    @Mock
    private ChatMessageDao chatMessageDao;

    @InjectMocks
    private ChatMessageService service;

    private ChatMessage message(int id, Boolean anonymous) {
        ChatMessage m = new ChatMessage();
        m.setId(id);
        m.setRoomId(1);
        m.setUserId(7);
        m.setName("1层2号 张三");
        m.setAvatar("/files/a.png");
        m.setContent("你好");
        m.setTime("2026-12-07 10:00:00");
        m.setType("message");
        m.setSenderRole("USER");
        m.setIsAnonymous(anonymous);
        return m;
    }

    @Test
    void anonymousMessageCarriesNoIdentity() {
        when(chatMessageDao.findByRoomId(1, 0, 20)).thenReturn(List.of(message(1, true)));

        List<ChatMessageView> views = service.getRoomMessages(1, 0, 20);

        assertEquals(1, views.size());
        ChatMessageView view = views.get(0);
        assertTrue(view.getIsAnonymous());
        assertNull(view.getName(), "匿名消息不得带昵称");
        assertNull(view.getUserId(), "匿名消息不得带用户标识");
        assertNull(view.getAvatar(), "匿名消息不得带头像");
        assertEquals("你好", view.getContent(), "正文与时间照常返回");
        assertEquals("2026-12-07 10:00:00", view.getTime());
        assertEquals("USER", view.getSenderRole(), "发送者类型不是身份信息，匿名消息也保留");
    }

    @Test
    void realNameMessageKeepsIdentity() {
        when(chatMessageDao.findByRoomId(1, 0, 20)).thenReturn(List.of(message(2, false)));

        ChatMessageView view = service.getRoomMessages(1, 0, 20).get(0);

        assertFalse(view.getIsAnonymous());
        assertEquals("1层2号 张三", view.getName());
        assertEquals(7, view.getUserId());
        assertEquals("/files/a.png", view.getAvatar());
    }

    @Test
    void defaultsToTwentyMostRecent() {
        when(chatMessageDao.findByRoomId(1, 0, 20)).thenReturn(Collections.emptyList());
        service.getRoomMessages(1, null, null);
        verify(chatMessageDao).findByRoomId(1, 0, 20);
    }

    @Test
    void limitIsCappedAtOneHundred() {
        when(chatMessageDao.findByRoomId(1, 0, 100)).thenReturn(Collections.emptyList());
        service.getRoomMessages(1, 0, 10000);
        verify(chatMessageDao).findByRoomId(1, 0, 100);
    }

    @Test
    void nonPositiveLimitFallsBackToOne() {
        when(chatMessageDao.findByRoomId(1, 0, 1)).thenReturn(Collections.emptyList());
        service.getRoomMessages(1, 0, 0);
        service.getRoomMessages(1, 0, -5);
        verify(chatMessageDao, times(2)).findByRoomId(1, 0, 1);
    }

    @Test
    void negativeOffsetIsTreatedAsZero() {
        when(chatMessageDao.findByRoomId(1, 0, 20)).thenReturn(Collections.emptyList());
        service.getRoomMessages(1, -10, 20);
        verify(chatMessageDao).findByRoomId(1, 0, 20);
    }

    @Test
    void viewDoesNotLeakIdentityForMixedHistory() {
        when(chatMessageDao.findByRoomId(1, 0, 20))
                .thenReturn(List.of(message(1, true), message(2, false), message(3, true)));
        List<ChatMessageView> views = service.getRoomMessages(1, 0, 20);
        assertNull(views.get(0).getName());
        assertEquals("1层2号 张三", views.get(1).getName());
        assertNull(views.get(2).getUserId());
    }
}
