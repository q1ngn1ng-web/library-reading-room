package com.example.controller;

import com.example.common.Result;
import com.example.entity.ChatRoom;
import com.example.service.ChatRoomService;
import org.springframework.web.bind.annotation.*;

import javax.annotation.Resource;
import java.util.List;
import com.example.common.AdminOnly;

@RestController
@RequestMapping("/chatRoom")
public class ChatRoomController {
    @Resource
    private ChatRoomService chatRoomService;

    @Resource
    private com.example.common.ws.RoomRegistry roomRegistry;

    @AdminOnly
    @PostMapping
    public Result createRoom(@RequestBody ChatRoom room) {
        return Result.success(chatRoomService.createRoom(room));
    }

    /**
     * 更新聊天室可用状态（启用/禁用）
     */
    @AdminOnly
    @PutMapping("/{id}/available")
    public Result updateAvailableStatus(@PathVariable Integer id, @RequestParam Boolean status) {
        chatRoomService.updateRoomStatus(id, status);
        return Result.success();
    }

    /**
     * 更新聊天室发言状态（允许/禁言）
     */
    @AdminOnly
    @PutMapping("/{id}/chat")
    public Result updateChatStatus(@PathVariable Integer id, @RequestParam Boolean status) {
        chatRoomService.updateRoomChatStatus(id, status);
        return Result.success();
    }

    @GetMapping("/list")
    public Result getAllRooms() {
        List<ChatRoom> rooms = chatRoomService.findAll();
        rooms.forEach(this::withOnlineCount);
        return Result.success(rooms);
    }

    @GetMapping("/{id}")
    public Result getRoomDetail(@PathVariable Integer id) {
        return Result.success(withOnlineCount(chatRoomService.findById(id)));
    }

    /**
     * 房间的在线人数以登记组件为准。chat_room.currentUser 这一列不再维护（保留列，等下次结构迁移时删除）。
     */
    private ChatRoom withOnlineCount(ChatRoom room) {
        if (room != null) {
            room.setCurrentUser(roomRegistry.size(room.getId()));
        }
        return room;
    }

    /**
     * 删除聊天室
     */
    @AdminOnly
    @DeleteMapping("/{id}")
    public Result deleteRoom(@PathVariable Integer id) {
        chatRoomService.deleteRoom(id);
        return Result.success();
    }
}