package com.example.common;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import javax.annotation.Resource;

@Configuration
public class WebConfig implements WebMvcConfigurer {

    @Resource
    private JwtInterceptor jwtInterceptor;

    // 拦截范围是"全部路径"，哪些不要登录由 PublicEndpoints 一份清单决定。
    // 此前是逐条 addPathPatterns，新增控制器忘了登记就会裸奔（/chatroom、/chat、/notice 都出过这事）
    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(jwtInterceptor)
                .addPathPatterns("/**")
                // WebSocket 握手由容器直接升级连接，不经过这里；它在自己的握手逻辑里验签令牌
                .excludePathPatterns("/imserver/**");
    }
}
