package com.example.exception;

/** 认证失效（无 token / 验签失败 / 解析失败）：全局处理器返回 HTTP 401 + code "401"。 */
public class UnauthorizedException extends RuntimeException {
    public UnauthorizedException(String msg) {
        super(msg);
    }
}
