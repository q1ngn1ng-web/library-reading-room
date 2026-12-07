package com.example.common.ws;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.websocket.CloseReason;
import javax.websocket.Session;
import java.io.IOException;

/**
 * 容器会话的发送适配器。
 *
 * 容器的阻塞发送不允许两个线程同时写同一个会话：后者会拿到 IllegalStateException，
 * 而原来的代码只捕获 IOException，这个异常会从广播循环里冒出去，排在后面的会话就收不到了。
 * 这里用一把锁把同一会话的发送串行化；任何异常（不只是 IO 异常）都关闭该连接并抛出去，
 * 由登记组件按会话单独处理。
 *
 * 超时用 Tomcat 的会话属性设置：阻塞发送超过 5 秒写不进去就抛异常，连接随即被关闭，
 * 不会让一个卡住的连接永远占着发送线程。
 */
public class WebSocketSessionChannel implements SessionChannel {

    private static final Logger log = LoggerFactory.getLogger(WebSocketSessionChannel.class);

    /** Tomcat 的阻塞发送超时属性名 */
    static final String BLOCKING_SEND_TIMEOUT = "org.apache.tomcat.websocket.BLOCKING_SEND_TIMEOUT";
    static final long SEND_TIMEOUT_MS = 5000;

    private final Session session;
    private final Object sendLock = new Object();

    public WebSocketSessionChannel(Session session) {
        this.session = session;
        session.getUserProperties().put(BLOCKING_SEND_TIMEOUT, SEND_TIMEOUT_MS);
    }

    @Override
    public String id() {
        return session.getId();
    }

    @Override
    public boolean isOpen() {
        return session.isOpen();
    }

    @Override
    public void send(String text) {
        synchronized (sendLock) {
            if (!session.isOpen()) {
                return;
            }
            try {
                session.getBasicRemote().sendText(text);
            } catch (IOException | RuntimeException e) {
                close("发送失败");
                throw new ChannelSendException("向会话 " + session.getId() + " 发送失败", e);
            }
        }
    }

    @Override
    public void close(String reason) {
        if (!session.isOpen()) {
            return;
        }
        try {
            session.close(new CloseReason(CloseReason.CloseCodes.UNEXPECTED_CONDITION, reason));
        } catch (IOException | RuntimeException e) {
            log.debug("关闭会话 {} 失败: {}", session.getId(), e.getMessage());
        }
    }

    /** 发送失败（IO 异常、超时、并发写等）。调用方按会话单独处理，不影响其它会话。 */
    public static class ChannelSendException extends RuntimeException {

        public ChannelSendException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
