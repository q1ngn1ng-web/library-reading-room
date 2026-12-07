package com.example.common;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.server.standard.ServerEndpointExporter;

/**
 * 只保留原生 WebSocket：聊天走的是 @ServerEndpoint（/imserver/{roomId}）。
 * 原先还注册了一套 STOMP 消息代理端点（/ws-reservation），没有任何客户端使用，已删除——
 * 对外少开一个没人使用的入口，就少一份被扫描和攻击的面。
 */
@Configuration
@EnableWebSocket
public class WebSocketConfig {
    /**
     * 注入一个ServerEndpointExporter,该Bean会自动注册使用@ServerEndpoint注解申明的websocket endpoint
     */
    @Bean
    public ServerEndpointExporter serverEndpointExporter() {
        return new ServerEndpointExporter();
    }
}
