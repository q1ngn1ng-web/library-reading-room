package com.example.common;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 限流拦截器：换成官方 Guava 之后行为不变——令牌桶放行，超出部分立即 429（快速失败，不排队）。
 * 阈值通过系统属性在类加载前注入：拦截器里的令牌桶是静态字段，类一加载就定好了。
 */
class RateLimiterInterceptorTest {

    private static RateLimiterInterceptor interceptor;

    @BeforeAll
    static void setUp() {
        System.setProperty("ratelimit.qps", "1");
        interceptor = new RateLimiterInterceptor();
    }

    @Test
    void allowsTheFirstRequestThenRejectsWith429() throws Exception {
        MockHttpServletResponse first = new MockHttpServletResponse();
        assertTrue(interceptor.preHandle(new MockHttpServletRequest("GET", "/seats/status"), first, new Object()));

        MockHttpServletResponse second = new MockHttpServletResponse();
        assertFalse(interceptor.preHandle(new MockHttpServletRequest("GET", "/seats/status"), second, new Object()),
                "1 QPS 下紧跟的第二条请求拿不到令牌");
        assertEquals(429, second.getStatus());
        assertTrue(second.getContentAsString().contains("请求过于频繁"), second.getContentAsString());
    }

    @Test
    void limitRecoversAfterTheBucketRefills() throws Exception {
        Thread.sleep(1100); // 1 QPS：大约一秒后补回一个令牌
        MockHttpServletResponse response = new MockHttpServletResponse();
        assertTrue(interceptor.preHandle(new MockHttpServletRequest("GET", "/seats/status"), response, new Object()));
    }
}
