package com.example.service;

/**
 * 模型服务的 HTTP 调用。抽成接口只是为了单测能替换掉它、不联网；
 * 线上实现见 HttpLlmClient。
 */
public interface LlmClient {

    /**
     * @param url         接口地址
     * @param bearerToken 鉴权令牌
     * @param jsonBody    请求体
     * @return 响应体原文
     * @throws LlmCallException HTTP 非 2xx，或网络层面失败
     */
    String post(String url, String bearerToken, String jsonBody);
}
