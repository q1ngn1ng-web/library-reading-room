package com.example.common;

import com.auth0.jwt.exceptions.JWTVerificationException;

/** 令牌签名与有效期都没问题，但签发之后口令已被修改或重置——即令牌已被吊销 */
public class TokenRevokedException extends JWTVerificationException {

    public TokenRevokedException(String message) {
        super(message);
    }
}
