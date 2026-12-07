package com.example.service;

import cn.hutool.http.HttpRequest;
import cn.hutool.http.HttpResponse;
import org.springframework.stereotype.Component;

/** LlmClient 的线上实现：hutool 发 POST，非 2xx 一律抛 LlmCallException */
@Component
public class HttpLlmClient implements LlmClient {

    private static final int TIMEOUT_MS = 20000;

    @Override
    public String post(String url, String bearerToken, String jsonBody) {
        HttpResponse response;
        try {
            response = HttpRequest.post(url)
                    .header("Authorization", "Bearer " + bearerToken)
                    .header("Content-Type", "application/json")
                    .body(jsonBody)
                    .timeout(TIMEOUT_MS)
                    .execute();
        } catch (RuntimeException e) {
            throw new LlmCallException("模型服务连接失败: " + e.getMessage(), e);
        }
        try {
            int status = response.getStatus();
            if (status < 200 || status >= 300) {
                // 响应体可能很长，也可能带敏感信息，只截前 200 个字符进日志
                throw new LlmCallException("模型服务返回 HTTP " + status + ": " + abbreviate(response.body()));
            }
            return response.body();
        } finally {
            response.close();
        }
    }

    private static String abbreviate(String body) {
        if (body == null) {
            return "";
        }
        return body.length() <= 200 ? body : body.substring(0, 200) + "...";
    }
}
