package com.example.service;

/** 模型服务调用失败（HTTP 非 2xx、连接超时等）。与"模型输出不合格"区分开：前者该回复暂不可用，后者该重试 */
public class LlmCallException extends RuntimeException {

    public LlmCallException(String message) {
        super(message);
    }

    public LlmCallException(String message, Throwable cause) {
        super(message, cause);
    }
}
