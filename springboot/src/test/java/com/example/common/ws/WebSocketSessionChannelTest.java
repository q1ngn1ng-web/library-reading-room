package com.example.common.ws;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.websocket.CloseReason;
import javax.websocket.RemoteEndpoint;
import javax.websocket.Session;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/** 发送适配器：同一会话串行发送、超时属性、失败即关闭 */
class WebSocketSessionChannelTest {

    private Session session;
    private RemoteEndpoint.Basic basic;
    private Map<String, Object> userProperties;

    @BeforeEach
    void setUp() {
        session = mock(Session.class);
        basic = mock(RemoteEndpoint.Basic.class);
        userProperties = new HashMap<>();
        when(session.getId()).thenReturn("s1");
        when(session.isOpen()).thenReturn(true);
        when(session.getBasicRemote()).thenReturn(basic);
        when(session.getUserProperties()).thenReturn(userProperties);
    }

    @Test
    void setsTheBlockingSendTimeoutOnTheSession() {
        new WebSocketSessionChannel(session);

        assertEquals(WebSocketSessionChannel.SEND_TIMEOUT_MS,
                userProperties.get(WebSocketSessionChannel.BLOCKING_SEND_TIMEOUT),
                "单次阻塞发送超过 5 秒就放弃并关闭连接");
    }

    @Test
    void sendsThroughTheBasicEndpoint() throws Exception {
        WebSocketSessionChannel channel = new WebSocketSessionChannel(session);

        channel.send("hello");

        verify(basic).sendText("hello");
    }

    @Test
    void concurrentSendsToOneSessionAreSerialised() throws Exception {
        // 模拟容器的行为：两个线程同时写同一个会话时，第二个会拿到 IllegalStateException
        AtomicInteger inFlight = new AtomicInteger();
        doAnswer(invocation -> {
            if (inFlight.incrementAndGet() > 1) {
                throw new IllegalStateException("The remote endpoint was in state [TEXT_PARTIAL_WRITING]");
            }
            Thread.sleep(5);
            inFlight.decrementAndGet();
            return null;
        }).when(basic).sendText(anyString());
        WebSocketSessionChannel channel = new WebSocketSessionChannel(session);

        int senders = 4;
        int perSender = 20;
        ExecutorService pool = Executors.newFixedThreadPool(senders);
        CountDownLatch done = new CountDownLatch(senders);
        try {
            for (int i = 0; i < senders; i++) {
                pool.submit(() -> {
                    for (int j = 0; j < perSender; j++) {
                        channel.send("x");
                    }
                    done.countDown();
                });
            }
            assertTrue(done.await(10, TimeUnit.SECONDS));
            verify(basic, times(senders * perSender)).sendText(anyString());
            verify(session, never()).close(any(CloseReason.class));
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void anySendFailureClosesTheConnectionAndIsReported() throws Exception {
        doThrow(new IllegalStateException("concurrent write")).when(basic).sendText(anyString());
        WebSocketSessionChannel channel = new WebSocketSessionChannel(session);

        assertThrows(WebSocketSessionChannel.ChannelSendException.class, () -> channel.send("x"));

        verify(session).close(any(CloseReason.class));
    }

    @Test
    void ioFailureAlsoClosesTheConnection() throws Exception {
        doThrow(new java.io.IOException("broken pipe")).when(basic).sendText(anyString());
        WebSocketSessionChannel channel = new WebSocketSessionChannel(session);

        assertThrows(WebSocketSessionChannel.ChannelSendException.class, () -> channel.send("x"));

        verify(session).close(any(CloseReason.class));
    }

    @Test
    void closedSessionIsNotWrittenTo() throws Exception {
        when(session.isOpen()).thenReturn(false);
        WebSocketSessionChannel channel = new WebSocketSessionChannel(session);

        channel.send("x");

        verify(basic, never()).sendText(anyString());
    }
}
