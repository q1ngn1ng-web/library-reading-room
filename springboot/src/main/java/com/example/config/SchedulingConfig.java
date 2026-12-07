package com.example.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

/**
 * 定时任务的线程池：2 个线程，两个定时任务（预约兜底结算、聊天室踢人）各用一个，
 * 其中一个在发送上卡住不会拖住另一个。
 *
 * 为什么不用 Spring Boot 的 `spring.task.scheduling.pool.size`：
 * 那个自动配置带 `@ConditionalOnMissingBean(TaskScheduler…)`，而项目启用了 `@EnableWebSocket`，
 * 它自带一个名为 `defaultSockJsTaskScheduler` 的单线程调度器，自动配置因此退让；
 * 定时任务最终落到兜底的单线程调度器上，配置写了也不生效。所以这里显式声明，并标为 @Primary，
 * 让定时任务明确用这一个。
 */
@Configuration
public class SchedulingConfig {

    @Bean(name = "taskScheduler")
    @Primary
    public ThreadPoolTaskScheduler taskScheduler() {
        ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(2);
        scheduler.setThreadNamePrefix("scheduling-");
        return scheduler;
    }
}
