package com.example.controller;

import cn.hutool.core.util.StrUtil;
import com.example.common.Result;
import com.example.dao.ReservationDao;
import com.example.entity.Reservation;
import com.example.entity.ReservationStatus;
import com.example.service.AssistantService;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import javax.annotation.Resource;
import javax.servlet.http.HttpServletRequest;
import java.util.Date;
import java.util.Map;

/**
 * AI 助手 REST 端点（assistant-page 变更）：侧边栏助手页的问答入口。
 * 与聊天室内 @助手 共用 AssistantService；联动准入语义一致——仅持有效预约的用户可使用。
 */
@RestController
@RequestMapping("/assistant")
public class AssistantController {

    @Resource
    private AssistantService assistantService;

    @Resource
    private ReservationDao reservationDao;

    @PostMapping("/ask")
    public Result ask(@RequestBody Map<String, String> body, HttpServletRequest request) {
        Integer userId = (Integer) request.getAttribute("userId");
        if (userId == null) {
            return Result.error("未登录或会话已过期");
        }
        if (!assistantService.isEnabled()) {
            return Result.error("助手暂未启用（未配置 LLM_API_KEY）");
        }
        String question = body == null ? null : body.get("question");
        if (StrUtil.isBlank(question)) {
            return Result.error("请输入问题");
        }
        if (question.length() > 100) {
            return Result.error("问题太长了，请精简到 100 字以内");
        }
        // 联动准入：当前有效预约（SUCCESS 未过签到时限，或 CHECKED_IN）
        Reservation cur = reservationDao.findCurrentByUserId(userId);
        boolean valid = cur != null && (cur.getStatus() == ReservationStatus.CHECKED_IN.getCode()
                || (cur.getStatus() == ReservationStatus.SUCCESS.getCode()
                    && cur.getTimeoutAt() != null && new Date().before(cur.getTimeoutAt())));
        if (!valid) {
            return Result.error("AI 助手仅对在馆读者开放：请先完成座位预约");
        }
        if (!assistantService.tryAcquireQuota(userId)) {
            return Result.error("提问太频繁啦，一分钟后再试");
        }
        String reply = assistantService.answer(userId, question.trim());
        if (reply == null) {
            return Result.error("助手暂未启用");
        }
        return Result.success(reply);
    }
}
