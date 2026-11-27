package com.example.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.task.TaskExecutionAutoConfiguration;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.*;

class AsyncMemoryBudgetTest {
    @Test void application_configuration_limits_workers_and_rejects_when_the_queue_is_full() {
        new ApplicationContextRunner().withInitializer(new ConfigDataApplicationContextInitializer())
                .withConfiguration(AutoConfigurations.of(TaskExecutionAutoConfiguration.class))
                .withPropertyValues("spring.profiles.active=test").run(context -> {
                    var executor = context.getBean("applicationTaskExecutor", ThreadPoolTaskExecutor.class);
                    var started = new CountDownLatch(2); var release = new CountDownLatch(1); var done = new CountDownLatch(4);
                    Runnable blocking = () -> {
                        started.countDown();
                        try { if (!release.await(5, TimeUnit.SECONDS)) throw new AssertionError("worker timeout"); }
                        catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new AssertionError(e); }
                        finally { done.countDown(); }
                    };
                    try {
                        executor.execute(blocking); executor.execute(blocking);
                        assertThat(started.await(3, TimeUnit.SECONDS)).isTrue();
                        executor.execute(blocking); executor.execute(blocking);
                        assertThatThrownBy(() -> executor.execute(() -> {})).isInstanceOf(TaskRejectedException.class);
                    } finally { release.countDown(); }
                    assertThat(done.await(3, TimeUnit.SECONDS)).isTrue();
                });
    }
}
