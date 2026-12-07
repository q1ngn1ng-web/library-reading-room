package com.example.it;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 定时任务用的是显式声明的 2 线程调度器，而不是 @EnableWebSocket 自带的单线程调度器。
 */
@Tag("it")
class SchedulingIT extends AbstractIntegrationTest {

    @Autowired
    private ApplicationContext context;

    @Test
    void primaryTaskSchedulerHasTwoThreads() {
        Map<String, TaskScheduler> schedulers = context.getBeansOfType(TaskScheduler.class);
        assertTrue(schedulers.containsKey("taskScheduler"), "应存在显式声明的调度器: " + schedulers.keySet());

        TaskScheduler primary = context.getBean(TaskScheduler.class); // 有 @Primary 时取主候选
        assertTrue(primary instanceof ThreadPoolTaskScheduler);
        assertEquals(2, ((ThreadPoolTaskScheduler) primary).getPoolSize());
    }
}
