package com.rcjabin.notification.scheduler;

import com.rcjabin.notification.application.DeliveryEngine;
import com.rcjabin.notification.domain.NotificationTask;
import com.rcjabin.notification.persistence.NotificationRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

@Component
public class AdaptiveNotificationScheduler implements SchedulerSignal, SmartLifecycle {
    private final NotificationRepository repository;
    private final DeliveryEngine engine;
    private final Clock clock;
    private final int batchSize;
    private final long maxIdleMillis;
    private final boolean enabled;
    private final Object monitor = new Object();
    private volatile boolean running;
    private Thread worker;

    public AdaptiveNotificationScheduler(NotificationRepository repository, DeliveryEngine engine, Clock clock,
                                         @Value("${notification.scheduler.batch-size:100}") int batchSize,
                                         @Value("${notification.scheduler.max-idle-millis:5000}") long maxIdleMillis,
                                         @Value("${notification.scheduler.enabled:true}") boolean enabled) {
        this.repository = repository;
        this.engine = engine;
        this.clock = clock;
        this.batchSize = batchSize;
        this.maxIdleMillis = maxIdleMillis;
        this.enabled = enabled;
    }

    @Override
    public void start() {
        if (!enabled || running) return;
        running = true;
        worker = new Thread(this::runLoop, "notification-adaptive-scheduler");
        worker.setDaemon(true);
        worker.start();
    }

    @Override
    public void stop() {
        running = false;
        signal();
        if (worker != null) {
            try {
                worker.join(3000L);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    @Override
    public boolean isRunning() { return running; }

    @Override
    public int getPhase() { return Integer.MAX_VALUE; }

    @Override
    public boolean isAutoStartup() { return true; }

    @Override
    public void stop(Runnable callback) {
        stop();
        callback.run();
    }

    @Override
    public void signal() {
        synchronized (monitor) {
            monitor.notifyAll();
        }
    }

    public int runOnce() {
        Instant now = clock.instant();
        List<NotificationTask> due = repository.findDue(now, batchSize);
        for (NotificationTask task : due) {
            engine.processCandidate(task);
        }
        return due.size();
    }

    public long calculateWaitMillis(Instant now, Optional<Instant> next) {
        if (!next.isPresent()) return maxIdleMillis;
        long delay = Duration.between(now, next.get()).toMillis();
        return Math.max(1L, Math.min(delay, maxIdleMillis));
    }

    private void runLoop() {
        while (running) {
            try {
                int processed = runOnce();
                if (processed >= batchSize) continue;
                Instant now = clock.instant();
                long waitMillis = calculateWaitMillis(now, repository.findNextFuture(now));
                synchronized (monitor) {
                    if (running) monitor.wait(waitMillis);
                }
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                running = false;
            } catch (RuntimeException error) {
                synchronized (monitor) {
                    try {
                        monitor.wait(Math.min(1000L, maxIdleMillis));
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        running = false;
                    }
                }
            }
        }
    }
}
