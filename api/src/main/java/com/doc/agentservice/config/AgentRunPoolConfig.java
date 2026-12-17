package com.doc.agentservice.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

@Configuration
public class AgentRunPoolConfig {

    /**
     * 跑 Agent 任务的线程池。同时最多跑 {@code max-concurrent-tasks} 个，多出来的最多排
     * {@code max-queued-tasks} 个：流已经开着，排队时只收到心跳，轮到了再收到 {@code task_started}。
     * 排队也满了就拒绝，任务以 {@code queue_full} 结束（见 {@code AgentTaskService}）。
     *
     * <p>核心线程数等于最大线程数：队列满了宁可拒绝，也不多开线程，并发多了模型接口的限流会更常见。</p>
     */
    @Bean(destroyMethod = "shutdown")
    public ThreadPoolExecutor agentRunPool(
            @Value("${ai.agent.max-concurrent-tasks}") int maxConcurrentTasks,
            @Value("${ai.agent.max-queued-tasks}") int maxQueuedTasks) {
        AtomicInteger counter = new AtomicInteger();
        return new ThreadPoolExecutor(
                maxConcurrentTasks, maxConcurrentTasks,
                0L, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(maxQueuedTasks),
                runnable -> new Thread(runnable, "agent-run-" + counter.incrementAndGet()));
    }
}
