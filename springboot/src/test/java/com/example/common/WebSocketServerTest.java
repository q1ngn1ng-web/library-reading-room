package com.example.common;

import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.example.common.ws.RoomRegistry;
import com.example.common.ws.WebSocketSessionChannel;
import com.example.entity.Admin;
import com.example.entity.ChatMessage;
import com.example.entity.ChatRoom;
import com.example.entity.User;
import com.example.service.AdminService;
import com.example.service.AssistantService;
import com.example.service.ChatMessageService;
import com.example.service.ChatRoomService;
import com.example.service.ReservationService;
import com.example.service.UserService;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import javax.websocket.CloseReason;
import javax.websocket.RemoteEndpoint;
import javax.websocket.Session;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/**
 * WebSocket 层的准入、消息约束与广播协议。直接驱动 onOpen / onMessage / onClose，
 * 不启动容器：会话登记在真实的 RoomRegistry 里，发送通道是包着模拟会话的适配器。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class WebSocketServerTest {

    @Mock
    private ChatRoomService chatRoomService;
    @Mock
    private UserService userService;
    @Mock
    private AdminService adminService;
    @Mock
    private ReservationService reservationService;
    @Mock
    private ChatMessageService chatMessageService;
    @Mock
    private AssistantService assistantService;

    private RoomRegistry registry;
    private WebSocketServer server;

    @BeforeAll
    static void initJwtSecret() throws Exception {
        Field secret = JwtTokenUtils.class.getDeclaredField("SECRET");
        secret.setAccessible(true);
        secret.set(null, "unit-test-secret");
        Field hours = JwtTokenUtils.class.getDeclaredField("EXPIRE_HOURS");
        hours.setAccessible(true);
        hours.set(null, 4);
    }

    @BeforeEach
    void setUp() throws Exception {
        registry = new RoomRegistry(Runnable::run); // 同步发送，断言更直接
        setStatic("staticRegistry", registry);
        setStatic("staticChatRoomService", chatRoomService);
        setStatic("staticUserService", userService);
        setStatic("staticAdminService", adminService);
        setStatic("staticReservationService", reservationService);
        setStatic("staticChatMessageService", chatMessageService);
        setStatic("staticAssistantService", assistantService);
        server = new WebSocketServer();
        when(chatMessageService.add(any())).thenAnswer(invocation -> invocation.getArgument(0));
    }

    private static void setStatic(String name, Object value) throws Exception {
        Field field = WebSocketServer.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(null, value);
    }

    /** 一个模拟的客户端连接：记录服务端发来的每一条消息 */
    private static final class Client {
        final Session session;
        final RemoteEndpoint.Basic basic;
        final List<String> sent = new ArrayList<>();

        Client(String id, String token) {
            session = mock(Session.class);
            basic = mock(RemoteEndpoint.Basic.class);
            when(session.getId()).thenReturn(id);
            when(session.isOpen()).thenReturn(true);
            when(session.getUserProperties()).thenReturn(new HashMap<>());
            when(session.getBasicRemote()).thenReturn(basic);
            Map<String, List<String>> params = token == null ? Map.of() : Map.of("token", List.of(token));
            when(session.getRequestParameterMap()).thenReturn(params);
            try {
                doAnswer(invocation -> {
                    sent.add(invocation.getArgument(0));
                    return null;
                }).when(basic).sendText(anyString());
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        }

        List<JSONObject> messagesOfType(String type) {
            List<JSONObject> result = new ArrayList<>();
            for (String text : sent) {
                JSONObject json = JSONUtil.parseObj(text);
                if (type.equals(json.getStr("type"))) {
                    result.add(json);
                }
            }
            return result;
        }

        boolean closed() {
            try {
                verify(session, atLeastOnce()).close(any(CloseReason.class));
                return true;
            } catch (AssertionError e) {
                return false;
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        }
    }

    private static ChatRoom room(int id, int floor, int maxUser) {
        ChatRoom room = new ChatRoom();
        room.setId(id);
        room.setFloor(floor);
        room.setIsAvailable(true);
        room.setIsChat(true);
        room.setMaxUser(maxUser);
        return room;
    }

    private static User user(int id, String nickname) {
        User user = new User();
        user.setId(id);
        user.setNickname(nickname);
        user.setAvatar("/files/u" + id + ".png");
        return user;
    }

    private static String token(int id, String role) {
        return JwtTokenUtils.genToken(id, role);
    }

    private void send(Client client, int roomId, String content, boolean anonymous, String clientId) {
        server.onMessage(JSONUtil.createObj()
                .set("type", "message")
                .set("content", content)
                .set("isAnonymous", anonymous)
                .set("clientId", clientId)
                .toString(), client.session, roomId);
    }

    // ---------- 准入 ----------

    @Test
    void userWithValidReservation_canJoinAnyFloorRoom() {
        // 用户 1 的预约在 1 楼；这里连的是 2 楼的房间。不限制楼层是既定行为，用例把它钉住。
        when(chatRoomService.findById(2)).thenReturn(room(2, 2, 10));
        when(userService.findById(1)).thenReturn(user(1, "张三"));
        when(reservationService.hasValidReservation(1)).thenReturn(true);
        Client client = new Client("s1", token(1, "user"));

        server.onOpen(client.session, 2);

        assertEquals(1, registry.size(2), "持 1 楼预约的用户可以进入 2 楼房间");
        assertFalse(client.closed());
        assertEquals(1, client.messagesOfType("userList").size());
    }

    @Test
    void userWithoutValidReservation_isRejected_andCountStaysZero() {
        when(chatRoomService.findById(1)).thenReturn(room(1, 1, 10));
        when(userService.findById(1)).thenReturn(user(1, "张三"));
        when(reservationService.hasValidReservation(1)).thenReturn(false);
        Client client = new Client("s1", token(1, "user"));

        server.onOpen(client.session, 1);
        server.onClose(client.session, 1); // 被拒的连接随后断开

        assertEquals(0, registry.size(1), "被拒的连接不改变人数");
        assertTrue(client.closed());
    }

    @Test
    void fullRoom_isRejected() {
        when(chatRoomService.findById(1)).thenReturn(room(1, 1, 1));
        when(userService.findById(1)).thenReturn(user(1, "张三"));
        when(userService.findById(2)).thenReturn(user(2, "李四"));
        when(reservationService.hasValidReservation(anyInt())).thenReturn(true);
        Client first = new Client("s1", token(1, "user"));
        Client second = new Client("s2", token(2, "user"));

        server.onOpen(first.session, 1);
        server.onOpen(second.session, 1);

        assertEquals(1, registry.size(1));
        assertTrue(second.closed());
    }

    @Test
    void adminJoinsWithoutReservation() {
        when(chatRoomService.findById(1)).thenReturn(room(1, 1, 10));
        Admin admin = new Admin();
        admin.setId(5);
        admin.setNickname("管理员2");
        admin.setAvatar("/files/a.png");
        when(adminService.findById(5)).thenReturn(admin);
        Client client = new Client("s1", token(5, "admin"));

        server.onOpen(client.session, 1);

        assertEquals(1, registry.size(1));
        verify(reservationService, never()).hasValidReservation(anyInt());
        assertEquals("[管理员]管理员2", registry.members(1).get(0).displayName());
    }

    @Test
    void sameUserTwice_isRejected_andOriginalStays() {
        when(chatRoomService.findById(1)).thenReturn(room(1, 1, 10));
        when(userService.findById(1)).thenReturn(user(1, "张三"));
        when(reservationService.hasValidReservation(1)).thenReturn(true);
        Client first = new Client("s1", token(1, "user"));
        Client second = new Client("s2", token(1, "user"));

        server.onOpen(first.session, 1);
        server.onOpen(second.session, 1);

        assertEquals(1, registry.size(1));
        assertTrue(second.closed());
        assertFalse(first.closed());
    }

    @Test
    void missingOrBadToken_isRejected() {
        when(chatRoomService.findById(1)).thenReturn(room(1, 1, 10));
        Client none = new Client("s1", null);
        Client bad = new Client("s2", "not-a-token");

        server.onOpen(none.session, 1);
        server.onOpen(bad.session, 1);

        assertEquals(0, registry.size(1));
        assertTrue(none.closed());
        assertTrue(bad.closed());
    }

    @Test
    void mutedRoom_isRejected() {
        ChatRoom muted = room(1, 1, 10);
        muted.setIsChat(false);
        when(chatRoomService.findById(1)).thenReturn(muted);
        Client client = new Client("s1", token(1, "user"));

        server.onOpen(client.session, 1);

        assertEquals(0, registry.size(1));
        assertTrue(client.closed());
    }

    // ---------- 消息约束 ----------

    private Client joinedUser(String sessionId, int userId, String nickname) {
        when(userService.findById(userId)).thenReturn(user(userId, nickname));
        when(reservationService.hasValidReservation(userId)).thenReturn(true);
        Client client = new Client(sessionId, token(userId, "user"));
        server.onOpen(client.session, 1);
        return client;
    }

    @Test
    void blankMessage_onlySenderGetsAnError() {
        when(chatRoomService.findById(1)).thenReturn(room(1, 1, 10));
        Client sender = joinedUser("s1", 1, "张三");
        Client other = joinedUser("s2", 2, "李四");

        send(sender, 1, "   ", false, "c1");

        assertEquals(1, sender.messagesOfType("error").size());
        assertTrue(sender.messagesOfType("error").get(0).getStr("message").contains("不能为空"));
        assertTrue(other.messagesOfType("message").isEmpty(), "房间内其他人收不到");
        verify(chatMessageService, never()).add(any());
    }

    @Test
    void tooLongMessage_onlySenderGetsAnError() {
        when(chatRoomService.findById(1)).thenReturn(room(1, 1, 10));
        Client sender = joinedUser("s1", 1, "张三");
        Client other = joinedUser("s2", 2, "李四");

        send(sender, 1, "字".repeat(257), false, "c1");

        assertEquals(1, sender.messagesOfType("error").size());
        assertTrue(sender.messagesOfType("error").get(0).getStr("message").contains("255"));
        assertTrue(other.messagesOfType("message").isEmpty());
        verify(chatMessageService, never()).add(any());
    }

    @Test
    void messageOfExactly255Characters_isAccepted() {
        when(chatRoomService.findById(1)).thenReturn(room(1, 1, 10));
        Client sender = joinedUser("s1", 1, "张三");

        send(sender, 1, "字".repeat(255), false, "c1");

        assertEquals(1, sender.messagesOfType("message").size());
        verify(chatMessageService).add(any());
    }

    @Test
    void burstOfThree_onlyTwoAreBroadcast() {
        when(chatRoomService.findById(1)).thenReturn(room(1, 1, 10));
        Client sender = joinedUser("s1", 1, "张三");
        Client other = joinedUser("s2", 2, "李四");

        send(sender, 1, "一", false, "c1");
        send(sender, 1, "二", false, "c2");
        send(sender, 1, "三", false, "c3");

        assertEquals(2, other.messagesOfType("message").size(), "前两条被广播，第三条超速");
        assertEquals(1, sender.messagesOfType("error").size());
        assertTrue(sender.messagesOfType("error").get(0).getStr("message").contains("太快"));
        verify(chatMessageService, times(2)).add(any());
    }

    @Test
    void unregisteredSession_isIgnored() {
        when(chatRoomService.findById(1)).thenReturn(room(1, 1, 10));
        Client stranger = new Client("s9", token(9, "user"));

        send(stranger, 1, "你好", false, "c1");

        assertTrue(stranger.sent.isEmpty());
        verify(chatMessageService, never()).add(any());
    }

    @Test
    void heartbeat_isIgnored() {
        when(chatRoomService.findById(1)).thenReturn(room(1, 1, 10));
        Client client = joinedUser("s1", 1, "张三");

        server.onMessage("{\"type\":\"heartbeat\"}", client.session, 1);

        assertEquals(1, client.messagesOfType("userList").size(), "只有加入时的那一条用户列表");
        verify(chatMessageService, never()).add(any());
    }

    // ---------- 广播协议 ----------

    @Test
    void anonymousMessage_broadcastCarriesNoIdentity() {
        when(chatRoomService.findById(1)).thenReturn(room(1, 1, 10));
        Client sender = joinedUser("s1", 1, "张三");
        Client other = joinedUser("s2", 2, "李四");

        send(sender, 1, "悄悄话", true, "c-42");

        JSONObject broadcast = other.messagesOfType("message").get(0);
        assertEquals("悄悄话", broadcast.getStr("content"));
        assertTrue(broadcast.getBool("isAnonymous"));
        assertEquals("USER", broadcast.getStr("senderRole"));
        assertEquals("c-42", broadcast.getStr("clientId"), "客户端给的消息标识原样回显");
        assertFalse(broadcast.containsKey("name"), "匿名广播不带昵称");
        assertFalse(broadcast.containsKey("userId"), "匿名广播不带用户标识");
        assertFalse(broadcast.containsKey("avatar"), "匿名广播不带头像");
        // 库里仍然保留身份，举报要溯源
        verify(chatMessageService).add(argThat(saved -> "张三".equals(saved.getName()) && saved.getUserId().equals(1)));
    }

    @Test
    void realNameMessage_broadcastCarriesIdentityAndClientId() {
        when(chatRoomService.findById(1)).thenReturn(room(1, 1, 10));
        Client sender = joinedUser("s1", 1, "张三");
        Client other = joinedUser("s2", 2, "李四");

        send(sender, 1, "大家好", false, "c-7");

        JSONObject broadcast = other.messagesOfType("message").get(0);
        assertEquals("张三", broadcast.getStr("name"));
        assertEquals(1, broadcast.getInt("userId"));
        assertEquals("/files/u1.png", broadcast.getStr("avatar"));
        assertEquals("USER", broadcast.getStr("senderRole"));
        assertEquals("c-7", broadcast.getStr("clientId"));
        assertFalse(broadcast.getBool("isAnonymous"));
    }

    @Test
    void adminMessage_hasAdminSenderRoleAndNoUser() {
        when(chatRoomService.findById(1)).thenReturn(room(1, 1, 10));
        Admin admin = new Admin();
        admin.setId(5);
        admin.setNickname("管理员2");
        admin.setAvatar("/files/a.png");
        when(adminService.findById(5)).thenReturn(admin);
        Client manager = new Client("s1", token(5, "admin"));
        server.onOpen(manager.session, 1);
        Client reader = joinedUser("s2", 1, "张三");

        send(manager, 1, "请保持安静", false, "c-1");

        JSONObject broadcast = reader.messagesOfType("message").get(0);
        assertEquals("ADMIN", broadcast.getStr("senderRole"));
        assertNull(broadcast.get("userId"));
        verify(chatMessageService).add(argThat((ChatMessage saved) ->
                "ADMIN".equals(saved.getSenderRole()) && saved.getUserId() == null));
    }

    // ---------- 离开与踢人 ----------

    @Test
    void leaving_removesMemberAndNotifiesTheRoom() {
        when(chatRoomService.findById(1)).thenReturn(room(1, 1, 10));
        Client leaving = joinedUser("s1", 1, "张三");
        Client staying = joinedUser("s2", 2, "李四");
        int before = staying.messagesOfType("userList").size();

        server.onClose(leaving.session, 1);

        assertEquals(1, registry.size(1));
        assertEquals(before + 1, staying.messagesOfType("userList").size(), "房间里的人收到更新后的用户列表");
        JSONObject list = staying.messagesOfType("userList").get(staying.messagesOfType("userList").size() - 1);
        assertEquals(1, list.getJSONArray("users").size());
    }

    @Test
    void kickTask_closesOnlyUsersWithoutValidReservation() {
        when(chatRoomService.findById(1)).thenReturn(room(1, 1, 10));
        Client reader = joinedUser("s1", 1, "张三");
        Admin admin = new Admin();
        admin.setId(5);
        admin.setNickname("管理员2");
        when(adminService.findById(5)).thenReturn(admin);
        Client manager = new Client("s2", token(5, "admin"));
        server.onOpen(manager.session, 1);
        when(reservationService.hasValidReservation(1)).thenReturn(false); // 预约失效

        server.disconnectExpiredUsers();

        assertTrue(reader.closed(), "预约失效的读者被断开");
        assertFalse(manager.closed(), "管理员豁免");
    }

    @Test
    void kickTask_usesTheReservationServiceVerdict() {
        when(chatRoomService.findById(1)).thenReturn(room(1, 1, 10));
        Client reader = joinedUser("s1", 1, "张三");
        when(reservationService.hasValidReservation(1)).thenReturn(true);

        server.disconnectExpiredUsers();

        assertFalse(reader.closed());
        verify(reservationService, atLeastOnce()).hasValidReservation(1);
    }

    @Test
    void channelAdapterIsUsedForEveryRegisteredSession() {
        when(chatRoomService.findById(1)).thenReturn(room(1, 1, 10));
        Client client = joinedUser("s1", 1, "张三");
        assertTrue(registry.member(1, "s1").orElseThrow().channel() instanceof WebSocketSessionChannel);
        assertNotNull(client);
    }
}
