package com.example.dto;

import com.example.entity.ChatMessage;
import lombok.Data;

/**
 * 聊天消息的对外视图。匿名消息在这里剥掉发送者的昵称、标识与头像——
 * 库里仍然保留（举报要溯源），但不随任何读取接口出门。
 */
@Data
public class ChatMessageView {

    private Integer id;
    private Integer roomId;
    private String content;
    private String time;
    private String type;
    private Boolean isAnonymous;
    /** 发送者类型：USER / ADMIN / ASSISTANT（不是身份信息，匿名消息也保留） */
    private String senderRole;

    /** 仅实名消息有值 */
    private Integer userId;
    private String name;
    private String avatar;

    public static ChatMessageView of(ChatMessage message) {
        ChatMessageView view = new ChatMessageView();
        view.setId(message.getId());
        view.setRoomId(message.getRoomId());
        view.setContent(message.getContent());
        view.setTime(message.getTime());
        view.setType(message.getType());
        view.setSenderRole(message.getSenderRole());
        boolean anonymous = Boolean.TRUE.equals(message.getIsAnonymous());
        view.setIsAnonymous(anonymous);
        if (!anonymous) {
            view.setUserId(message.getUserId());
            view.setName(message.getName());
            view.setAvatar(message.getAvatar());
        }
        return view;
    }
}
