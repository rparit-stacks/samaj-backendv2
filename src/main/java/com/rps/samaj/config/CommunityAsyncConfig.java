package com.rps.samaj.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.concurrent.Executor;
import java.util.concurrent.ThreadPoolExecutor;

/**
 * Bounded executors for the community feature. Neither ever makes a request fail:
 * <ul>
 *   <li>communityExecutor: best-effort background work after a write (notifications, view/share counters).
 *       When the queue is full the task is dropped with a warning.</li>
 *   <li>communityReadExecutor: runs independent read statements in parallel. When saturated the caller runs the
 *       task itself, so the request still completes (just without parallelism).</li>
 * </ul>
 */
@Configuration
public class CommunityAsyncConfig {

    private static final Logger log = LoggerFactory.getLogger(CommunityAsyncConfig.class);

    @Bean(name = "communityExecutor")
    public Executor communityExecutor() {
        ThreadPoolTaskExecutor ex = new ThreadPoolTaskExecutor();
        ex.setCorePoolSize(2);
        ex.setMaxPoolSize(4);
        ex.setQueueCapacity(300);
        ex.setThreadNamePrefix("community-async-");
        ex.setRejectedExecutionHandler((r, executor) ->
                log.warn("community async queue full; dropping a best-effort task"));
        ex.initialize();
        return ex;
    }

    @Bean(name = "communityReadExecutor")
    public Executor communityReadExecutor() {
        ThreadPoolTaskExecutor ex = new ThreadPoolTaskExecutor();
        ex.setCorePoolSize(4);
        ex.setMaxPoolSize(8);
        ex.setQueueCapacity(64);
        ex.setThreadNamePrefix("community-read-");
        ex.setRejectedExecutionHandler(new ThreadPoolExecutor.CallerRunsPolicy());
        ex.initialize();
        return ex;
    }
}
