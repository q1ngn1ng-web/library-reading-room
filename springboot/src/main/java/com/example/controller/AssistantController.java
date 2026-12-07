package com.example.controller;

import cn.hutool.core.util.StrUtil;
import com.example.common.AuthContext;
import com.example.common.AuthPrincipal;
import com.example.common.Result;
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

    @PostMapping("/ask")
    public Result ask(@RequestBody Map<String, String> body, HttpServletRequest request) {
        AuthPrincipal principal = AuthContext.current(request);
        if (principal == null) {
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
        // 准入策略（assistant-v2）：页面对全体登录用户开放——查座/代约的主体恰是未预约的人；
        // 防滥用=登录态 + 限频。聊天室内 @助手 维持联动准入（聊天室自身准入即防线）。
        if (!assistantService.tryAcquireQuota(principal)) {
            return Result.error("提问太频繁啦，一分钟后再试");
        }
        String reply = assistantService.answer(principal, question.trim());
        if (reply == null) {
            return Result.error("助手暂未启用");
        }
        return Result.success(reply);
    }
}
