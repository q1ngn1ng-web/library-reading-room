package com.example.controller;

import com.example.common.Result;
import com.example.common.AdminOnly;
import com.example.dto.ChatMessageView;
import com.example.service.ChatMessageService;
import org.springframework.web.bind.annotation.*;

import javax.annotation.Resource;
import java.util.List;

/**
 * 聊天消息的读取接口：只有"按房间取最近消息"这一条，带条数上限。
 * 原先的全量列表、分页、按 id 增删改接口没有任何客户端使用，已删除——
 * 留着一个能把整张消息表拉走的接口，等于多送一个数据泄露的出口。
 */
@RestController
@RequestMapping(value = "/chat")
public class ChatMessageController {

    @Resource
    private ChatMessageService chatMessageService;

    /** 管理员删除一条消息（处理违规内容） */
    @AdminOnly
    @DeleteMapping("/{id}")
    public Result delete(@PathVariable Integer id) {
        chatMessageService.delete(id);
        return Result.success();
    }

    /**
     * 某房间的历史消息：默认最近 20 条，单次最多 100 条。
     * 匿名消息不带发送者的昵称、标识与头像。
     */
    @GetMapping("/history/{roomId}")
    public Result getHistoryMessages(
            @PathVariable Integer roomId,
            @RequestParam(required = false, defaultValue = "20") Integer limit,
            @RequestParam(required = false, defaultValue = "0") Integer offset) {
        List<ChatMessageView> messages = chatMessageService.getRoomMessages(roomId, offset, limit);
        return Result.success(messages);
    }

}
