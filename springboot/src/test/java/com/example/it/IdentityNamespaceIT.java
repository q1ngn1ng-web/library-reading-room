package com.example.it;

import cn.hutool.json.JSONUtil;
import com.example.common.AuthPrincipal;
import com.example.common.ws.WebSocketSessionChannel;
import com.example.common.WebSocketServer;
import com.example.dao.ChatMessageDao;
import com.example.dto.ChatMessageView;
import com.example.entity.ChatMessage;
import com.example.service.ChatMessageService;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import javax.websocket.RemoteEndpoint;
import javax.websocket.Session;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 身份命名空间：聊天消息记录的是"谁发的"，而不是一个可能撞号的数字。
 * 直接驱动 WebSocketServer 的消息处理（不建立真实连接），验证落库结果。
 */
@Tag("it")
class IdentityNamespaceIT extends AbstractIntegrationTest {

    @Autowired
    private ChatMessageDao chatMessageDao;

    @Autowired
    private ChatMessageService chatMessageService;

    @Autowired
    private com.example.common.ws.RoomRegistry registry;

    /** 一个已握手的会话：登记进房间（身份由服务端掌握，客户端传什么都不作数） */
    private Session joinRoom(int roomId, String sessionId, String role, int id, String name) {
        Session session = mock(Session.class);
        RemoteEndpoint.Basic basic = mock(RemoteEndpoint.Basic.class);
        when(session.getId()).thenReturn(sessionId);
        when(session.isOpen()).thenReturn(true);
        when(session.getUserProperties()).thenReturn(new java.util.HashMap<>());
        when(session.getBasicRemote()).thenReturn(basic);
        com.example.common.ws.RoomRegistry.JoinResult join = registry.join(roomId,
                new WebSocketSessionChannel(session),
                new com.example.common.ws.RoomRegistry.SessionInfo(AuthPrincipal.of(role, id), name, "/files/a.png"),
                60);
        assertTrue(join.accepted(), join.reason());
        return session;
    }

    private ChatMessage send(int roomId, Session session, String content) {
        new WebSocketServer().onMessage(JSONUtil.createObj()
                .set("type", "message")
                .set("content", content)
                .set("isAnonymous", false)
                .toString(), session, roomId);
        return chatMessageDao.findByRoomId(roomId, 0, 10).get(0);
    }

    @Test
    void adminMessage_hasAdminSenderRoleAndNoUser() throws Exception {
        Row room = seedRoom();
        Session manager = joinRoom(room.id(), "s-admin", "admin", 5, "[管理员] 管理员2");

        ChatMessage saved = send(room.id(), manager, "大家好");

        assertEquals("ADMIN", saved.getSenderRole());
        assertNull(saved.getUserId(), "管理员的消息不关联任何用户账号（编号 5 可能正好是某位读者）");
        assertEquals("[管理员] 管理员2", saved.getName());
    }

    @Test
    void userMessage_keepsUserAndUserRole() throws Exception {
        Row room = seedRoom();
        Row user = seedUser();
        Session reader = joinRoom(room.id(), "s-user", "user", user.id(), user.text("nickname"));

        ChatMessage saved = send(room.id(), reader, "你好");

        assertEquals("USER", saved.getSenderRole());
        assertEquals(user.id(), saved.getUserId());
    }

    @Test
    void assistantMessage_needsNoPlaceholderUser() throws Exception {
        Row room = seedRoom();
        ChatMessage message = new ChatMessage();
        message.setRoomId(room.id());
        message.setUserId(null);
        message.setSenderRole("ASSISTANT");
        message.setName("[助手]");
        message.setAvatar("/files/default-avatar.png");
        message.setContent("3 楼当前没有符合条件的空座");
        message.setType("assistant");
        message.setIsAnonymous(false);
        message.setTime("2026-12-07 10:00:00");

        chatMessageService.add(message);

        ChatMessage saved = chatMessageDao.findByRoomId(room.id(), 0, 10).get(0);
        assertEquals("ASSISTANT", saved.getSenderRole());
        assertNull(saved.getUserId());
    }

    @Test
    void historyCarriesSenderRole() throws Exception {
        Row room = seedRoom();
        Row user = seedUser();
        Session reader = joinRoom(room.id(), "s-user", "user", user.id(), user.text("nickname"));
        send(room.id(), reader, "你好");

        List<ChatMessageView> history = chatMessageService.getRoomMessages(room.id(), 0, 10);

        assertEquals(1, history.size());
        assertEquals("USER", history.get(0).getSenderRole());
        assertEquals(user.id(), history.get(0).getUserId());
    }
}
