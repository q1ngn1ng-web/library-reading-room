package com.example.service;

import cn.hutool.core.util.StrUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Service;

import javax.annotation.Resource;

/**
 * 邮件通知服务（email-notify 变更，一期最小实现）。
 *
 * 降级设计：spring.mail.host 未配置时容器内无 JavaMailSender Bean，
 * ObjectProvider 拿到空 → 发送静默跳过并记日志，主流程零影响。
 */
@Service
public class MailService {

    private static final Logger log = LoggerFactory.getLogger(MailService.class);

    @Resource
    private ObjectProvider<JavaMailSender> mailSenderProvider;

    @Value("${spring.mail.username:}")
    private String from;

    /** SMTP 是否可用（决定"功能已启用/降级"的对外口径） */
    public boolean isEnabled() {
        return mailSenderProvider.getIfAvailable() != null && StrUtil.isNotBlank(from);
    }

    /**
     * 发送举报处理结果通知。
     * @return 是否真正发送（未配置/失败均返回 false，调用方只记日志）
     */
    public boolean sendReportHandled(String toEmail, String statusText, String handleNote) {
        if (StrUtil.isBlank(toEmail)) {
            return false;
        }
        JavaMailSender sender = mailSenderProvider.getIfAvailable();
        if (sender == null || StrUtil.isBlank(from)) {
            log.info("邮件未发送（SMTP 未配置），收件人: {}，状态: {}", toEmail, statusText);
            return false;
        }
        try {
            SimpleMailMessage msg = new SimpleMailMessage();
            msg.setFrom(from);
            msg.setTo(toEmail);
            msg.setSubject("【图书馆阅览室】你的举报已处理");
            msg.setText("你提交的违规举报已被管理员处理。\n"
                    + "处理结果：" + statusText + "\n"
                    + (StrUtil.isNotBlank(handleNote) ? "处理备注：" + handleNote + "\n" : "")
                    + "可登录系统在「我的举报」查看详情。");
            sender.send(msg);
            log.info("举报处理通知已发送: to={}, status={}", toEmail, statusText);
            return true;
        } catch (Exception e) {
            log.warn("举报处理通知发送失败（不影响处理流程）: to={}, {}", toEmail, e.getMessage());
            return false;
        }
    }
}
