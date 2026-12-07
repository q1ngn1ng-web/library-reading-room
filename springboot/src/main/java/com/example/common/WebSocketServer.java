package com.example.common;

import cn.hutool.core.date.DateUtil;
import cn.hutool.core.lang.Dict;
import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.auth0.jwt.interfaces.DecodedJWT;
import com.example.common.ws.RoomRegistry;
import com.example.common.ws.SessionChannel;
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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import javax.annotation.Resource;
import javax.websocket.CloseReason;
import javax.websocket.OnClose;
import javax.websocket.OnError;
import javax.websocket.OnMessage;
import javax.websocket.OnOpen;
import javax.websocket.Session;
import javax.websocket.server.PathParam;
import javax.websocket.server.ServerEndpoint;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * WebSocket 服务。
 * 握手协议：/imserver/{roomId}?token=<JWT>——身份、角色、昵称、头像全部由服务端
 * 验签 token 后从数据库反查，不信任任何客户端传入的身份字段。
 *
 * 会话状态（谁在房间里、人数、发送）全部交给 {@link RoomRegistry}：
 * 这里只负责握手鉴权、把容器会话适配成发送通道、以及消息的业务处理。
 */
@ServerEndpoint(value = "/imserver/{roomId}")
@Component
public class WebSocketServer implements InitializingBean {

    private static final Logger log = LoggerFactory.getLogger(WebSocketServer.class);

    /** 消息正文最长 255 个字符（与 chat_message.content 的列宽一致） */
    static final int MAX_CONTENT_LENGTH = 255;

    private static final String ASSISTANT_NAME = "[助手]";
    private static final String ASSISTANT_AVATAR = "/files/default-avatar.png";

    /** 助手回复在后台线程生成，不占用 WebSocket 的消息线程 */
    private static final ExecutorService assistantPool = Executors.newFixedThreadPool(2, runnable -> {
        Thread thread = new Thread(runnable, "assistant-worker");
        thread.setDaemon(true);
        return thread;
    });

    @Resource
    private ChatRoomService chatRoomService;

    @Resource
    private ChatMessageService chatMessageService;

    @Resource
    private AdminService adminService;

    @Resource
    private UserService userService;

    @Resource
    private AssistantService assistantService;

    @Resource
    private ReservationService reservationService;

    @Resource
    private RoomRegistry registry;

    // @ServerEndpoint 类由容器为每个连接各实例化一次，Spring 管理的实例与连接实例不是同一个对象，
    // 所以依赖通过静态字段转交（afterPropertiesSet）。
    static ChatMessageService staticChatMessageService;
    static AssistantService staticAssistantService;
    static ChatRoomService staticChatRoomService;
    static AdminService staticAdminService;
    static UserService staticUserService;
    static ReservationService staticReservationService;
    static RoomRegistry staticRegistry;

    @OnOpen
    public void onOpen(Session session, @PathParam("roomId") Integer roomId) {
        log.info("WebSocket连接请求: roomId={}", roomId);
        try {
            // 1. token 鉴权：身份以 token 为准，URL 不再携带任何身份参数
            String token = firstParam(session, "token");
            if (StrUtil.isBlank(token)) {
                session.close(new CloseReason(CloseReason.CloseCodes.CANNOT_ACCEPT, "缺少token，请重新登录"));
                return;
            }
            Integer userId;
            String role;
            try {
                DecodedJWT jwt = JwtTokenUtils.verifyToken(token);
                userId = JwtTokenUtils.getTokenUserId(jwt);
                role = JwtTokenUtils.getTokenRole(jwt);
            } catch (Exception e) {
                session.close(new CloseReason(CloseReason.CloseCodes.CANNOT_ACCEPT, "token无效，请重新登录"));
                return;
            }

            // 2. 房间是否存在、开放且允许发言（容量由登记组件在登记时原子校验）
            ChatRoom room = staticChatRoomService.findById(roomId);
            if (room == null || !room.getIsChat() || !room.getIsAvailable()) {
                session.close(new CloseReason(CloseReason.CloseCodes.CANNOT_ACCEPT,
                        room == null ? "聊天室不存在" : "聊天室已禁言"));
                return;
            }

            // 3. 身份信息（昵称/头像）从数据库反查；管理员豁免预约校验
            AuthPrincipal principal = AuthPrincipal.of(role, userId);
            String displayName;
            String avatar;
            if (principal.isAdmin()) {
                Admin admin = staticAdminService.findById(userId);
                if (admin == null) {
                    session.close(new CloseReason(CloseReason.CloseCodes.VIOLATED_POLICY, "管理员不存在"));
                    return;
                }
                displayName = "[管理员]" + admin.getNickname();
                avatar = admin.getAvatar();
                log.info("管理员 {} 访问聊天室 {}", userId, roomId);
            } else {
                User user = staticUserService.findById(userId);
                if (user == null) {
                    session.close(new CloseReason(CloseReason.CloseCodes.VIOLATED_POLICY, "用户不存在"));
                    return;
                }
                displayName = user.getNickname();
                avatar = user.getAvatar();
                // 准入：持有任意楼层的有效预约即可进入任意房间（不限制楼层）；判定只有预约服务这一份
                if (!staticReservationService.hasValidReservation(userId)) {
                    log.info("用户 {} 无有效预约，拒绝聊天室访问", userId);
                    session.close(new CloseReason(CloseReason.CloseCodes.VIOLATED_POLICY, "无有效预约，无法进入聊天室"));
                    return;
                }
            }

            // 4. 登记会话：容量校验、重复加入校验与登记原子完成。被拒绝的连接不改变人数。
            SessionChannel channel = new WebSocketSessionChannel(session);
            RoomRegistry.JoinResult join = staticRegistry.join(roomId, channel,
                    new RoomRegistry.SessionInfo(principal, displayName, avatar),
                    room.getMaxUser() == null ? 0 : room.getMaxUser());
            if (!join.accepted()) {
                session.close(new CloseReason(CloseReason.CloseCodes.CANNOT_ACCEPT, join.reason()));
                return;
            }
            broadcastUserList(roomId);
            log.info("[onOpen] 用户加入房间成功: roomId={}, principal={}, 当前房间人数={}",
                    roomId, principal, staticRegistry.size(roomId));
        } catch (Exception e) {
            log.error("处理WebSocket连接时发生错误", e);
            try {
                session.close(new CloseReason(CloseReason.CloseCodes.UNEXPECTED_CONDITION, "服务器内部错误"));
            } catch (IOException ex) {
                log.error("关闭WebSocket连接失败", ex);
            }
        }
    }

    @OnClose
    public void onClose(Session session, @PathParam("roomId") Integer roomId) {
        // 只有登记成功的会话才会被注销：被拒绝的连接走到这里什么都不做，人数不变
        boolean removed = staticRegistry.leave(roomId, session.getId());
        if (removed) {
            log.info("[onClose] 用户离开房间 roomId={}, session={}, 当前房间人数={}",
                    roomId, session.getId(), staticRegistry.size(roomId));
            broadcastUserList(roomId);
        }
    }

    @OnMessage
    public void onMessage(String message, Session fromSession, @PathParam("roomId") Integer roomId) {
        try {
            JSONObject json = JSONUtil.parseObj(message);
            String type = json.getStr("type");
            if ("heartbeat".equals(type)) {
                log.debug("收到心跳包，房间: {}", roomId);
                return;
            }
            if (!"message".equals(type)) {
                log.warn("未知消息类型: {}", type);
                return;
            }

            RoomRegistry.Member member = staticRegistry.member(roomId, fromSession.getId()).orElse(null);
            if (member == null) {
                log.warn("未登记的会话发来消息，已忽略: roomId={}, session={}", roomId, fromSession.getId());
                return;
            }

            String content = json.getStr("content");
            String text = content == null ? "" : content.trim();
            if (text.isEmpty()) {
                sendError(roomId, member, "消息不能为空");
                return;
            }
            if (text.length() > MAX_CONTENT_LENGTH) {
                sendError(roomId, member, "消息最长 " + MAX_CONTENT_LENGTH + " 个字符");
                return;
            }
            if (!member.tryAcquire()) {
                sendError(roomId, member, "发送太快了，请稍后再试");
                return;
            }

            // @助手 触发 LLM 助手：异步生成回复（避免阻塞 WS 线程），广播并落库
            if (text.startsWith(AssistantService.TRIGGER)) {
                handleAssistantMessage(roomId, member, text);
                return;
            }

            boolean anonymous = json.getBool("isAnonymous", false);
            AuthPrincipal principal = member.info().principal();
            ChatMessage chatMessage = new ChatMessage();
            chatMessage.setRoomId(roomId);
            chatMessage.setContent(text);
            chatMessage.setTime(DateUtil.now());
            chatMessage.setType("message");
            chatMessage.setIsAnonymous(anonymous);
            chatMessage.setName(member.info().displayName());
            chatMessage.setAvatar(member.info().avatar());
            chatMessage.setSenderRole(principal.isAdmin() ? "ADMIN" : "USER");
            // 管理员的消息不关联用户账号：消息表的外键只指向用户表，管理员编号会撞上同号的用户
            chatMessage.setUserId(principal.isUser() ? principal.getId() : null);

            chatMessage = staticChatMessageService.add(chatMessage);
            staticRegistry.broadcast(roomId, JSONUtil.toJsonStr(messagePayload(chatMessage, json.getStr("clientId"), anonymous)));
        } catch (Exception e) {
            log.error("处理消息失败: {}", e.getMessage(), e);
        }
    }

    /**
     * 广播体。匿名消息不带昵称、标识与头像：发送者靠回显的 clientId 认出自己发的消息，
     * 其他人无从得知是谁发的（库里仍然保留，举报要溯源）。
     */
    static Dict messagePayload(ChatMessage message, String clientId, boolean anonymous) {
        Dict payload = Dict.create()
                .set("type", "message")
                .set("id", message.getId())
                .set("roomId", message.getRoomId())
                .set("content", message.getContent())
                .set("time", message.getTime())
                .set("isAnonymous", anonymous)
                .set("senderRole", message.getSenderRole())
                .set("clientId", clientId);
        if (!anonymous) {
            payload.set("userId", message.getUserId())
                    .set("name", message.getName())
                    .set("avatar", message.getAvatar());
        }
        return payload;
    }

    /**
     * 处理 @助手 消息：限频 → 线程池异步生成回复 → 构造助手消息广播并落库。
     * 助手消息的发送者类型是 ASSISTANT，不关联任何用户账号。
     */
    private void handleAssistantMessage(Integer roomId, RoomRegistry.Member member, String content) {
        AuthPrincipal principal = member.info().principal();
        String question = content.substring(AssistantService.TRIGGER.length()).trim();

        if (!staticAssistantService.isEnabled()) {
            staticRegistry.broadcast(roomId, JSONUtil.toJsonStr(assistantMessage(
                    "助手暂未启用（未配置 LLM_API_KEY），可先到座位预约页查看实时空座。")));
            return;
        }
        if (!staticAssistantService.tryAcquireQuota(principal)) {
            staticRegistry.broadcast(roomId, JSONUtil.toJsonStr(assistantMessage(
                    "提问太频繁啦，一分钟后再问我一次。")));
            return;
        }
        final String q = question.isEmpty() ? "你能做什么？" : question;
        assistantPool.submit(() -> {
            try {
                String reply = staticAssistantService.answer(principal, q);
                if (reply == null) {
                    reply = "助手暂未启用。";
                }
                ChatMessage msg = new ChatMessage();
                msg.setRoomId(roomId);
                msg.setUserId(null);
                msg.setSenderRole("ASSISTANT");
                msg.setName(ASSISTANT_NAME);
                msg.setAvatar(ASSISTANT_AVATAR);
                msg.setContent(reply);
                msg.setType("assistant");
                msg.setIsAnonymous(false);
                msg.setTime(DateUtil.now());
                ChatMessage saved = staticChatMessageService.add(msg);
                staticRegistry.broadcast(roomId, JSONUtil.toJsonStr(assistantMessage(reply)
                        .set("id", saved.getId()).set("roomId", roomId).set("time", saved.getTime())));
            } catch (Exception e) {
                log.error("助手回复生成失败: roomId={}, q={}", roomId, q, e);
            }
        });
    }

    /** 助手消息的统一外形：发送者类型是助手，不关联用户 */
    private static Dict assistantMessage(String content) {
        return Dict.create()
                .set("type", "message").set("userId", null).set("senderRole", "ASSISTANT")
                .set("name", ASSISTANT_NAME).set("avatar", ASSISTANT_AVATAR).set("isAnonymous", false)
                .set("content", content);
    }

    /** 错误提示只回给发送者本人，不广播、不落库 */
    private static void sendError(Integer roomId, RoomRegistry.Member member, String text) {
        staticRegistry.sendTo(roomId, member.channel().id(), JSONUtil.toJsonStr(
                Dict.create().set("type", "error").set("message", text)));
    }

    private static void broadcastUserList(Integer roomId) {
        List<Dict> users = staticRegistry.members(roomId).stream()
                .map(info -> Dict.create()
                        .set("userId", String.valueOf(info.principal().getId()))
                        .set("role", info.principal().isAdmin() ? "admin" : "user")
                        .set("name", info.displayName())
                        .set("avatar", info.avatar()))
                .collect(java.util.stream.Collectors.toList());
        staticRegistry.broadcast(roomId, JSONUtil.toJsonStr(
                Dict.create().set("type", "userList").set("users", users)));
    }

    private static String firstParam(Session session, String name) {
        Map<String, List<String>> params = session.getRequestParameterMap();
        List<String> values = params == null ? null : params.get(name);
        return (values == null || values.isEmpty()) ? null : values.get(0);
    }

    @OnError
    public void onError(Session session, Throwable error) {
        // 客户端直接断开连接时容器也会回调这里，属于正常情况，只记 debug
        log.debug("[onError] 会话 {} 出现异常: {}", session == null ? "?" : session.getId(), error.getMessage());
    }

    /**
     * 定时检查：预约已失效的读者连接会被断开（管理员豁免）。
     * "预约是否有效"只调预约服务的只读判定，不在这里另写一套规则。
     */
    @Scheduled(fixedRate = 60000)
    public void disconnectExpiredUsers() {
        int disconnected = 0;
        for (Integer roomId : staticRegistry.roomIds()) {
            for (RoomRegistry.Member member : staticRegistry.sessions(roomId)) {
                AuthPrincipal principal = member.info().principal();
                if (!principal.isUser() || staticReservationService.hasValidReservation(principal.getId())) {
                    continue;
                }
                log.info("用户 {} 的预约已过期或无效，断开聊天室连接", principal.getId());
                member.channel().close("预约已过期，请重新预约");
                disconnected++;
            }
        }
        if (disconnected > 0) {
            log.info("共断开 {} 个预约失效用户的连接", disconnected);
        }
    }

    /**
     * 向指定用户单播消息（遍历他所在的房间；不在线则忽略——尽力而为）。
     * 只发给"读者"身份：管理员的编号与读者是两套序列，不能按编号混发。
     */
    public static void sendToUser(Integer userId, String type, Dict payload) {
        if (staticRegistry != null) {
            staticRegistry.sendToIdentity(AuthPrincipal.Type.USER, userId, JSONUtil.toJsonStr(payload.set("type", type)));
        }
    }

    /** 向所有在线管理员广播（无在线管理员则忽略） */
    public static void sendToAdmins(String type, Dict payload) {
        if (staticRegistry != null) {
            staticRegistry.sendToType(AuthPrincipal.Type.ADMIN, JSONUtil.toJsonStr(payload.set("type", type)));
        }
    }

    @Override
    public void afterPropertiesSet() {
        staticChatMessageService = chatMessageService;
        staticChatRoomService = chatRoomService;
        staticAdminService = adminService;
        staticUserService = userService;
        staticReservationService = reservationService;
        staticAssistantService = assistantService;
        staticRegistry = registry;
        log.info("WebSocketServer初始化完成，静态服务对象已注入");
    }
}
