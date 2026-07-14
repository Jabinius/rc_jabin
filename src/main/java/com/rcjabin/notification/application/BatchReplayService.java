package com.rcjabin.notification.application;

import com.rcjabin.notification.audit.AuditLogger;
import com.rcjabin.notification.domain.TaskStatus;
import com.rcjabin.notification.persistence.NotificationRepository;
import com.rcjabin.notification.scheduler.SchedulerSignal;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

@Service
public class BatchReplayService {
    private final NotificationRepository repository;
    private final SchedulerSignal scheduler;
    private final SupplierFailureMonitor monitor;
    private final AuditLogger auditLogger;
    private final Clock clock;

    public BatchReplayService(NotificationRepository repository, SchedulerSignal scheduler,
                              SupplierFailureMonitor monitor, AuditLogger auditLogger, Clock clock) {
        this.repository = repository;
        this.scheduler = scheduler;
        this.monitor = monitor;
        this.auditLogger = auditLogger;
        this.clock = clock;
    }

    public ReplayResult replay(String vendor, String operation, TaskStatus status, Instant from, Instant to) {
        String batchId = UUID.randomUUID().toString();
        Instant now = clock.instant();
        monitor.recover(vendor, operation);
        int count = repository.bulkReplay(vendor, status, from, to, batchId, now);
        Map<String, Object> event = new LinkedHashMap<String, Object>();
        event.put("timestamp", now.toString());
        event.put("event", "notification_bulk_replay");
        event.put("vendor", vendor);
        event.put("operation", operation);
        event.put("sourceStatus", status.name());
        event.put("replayBatchId", batchId);
        event.put("taskCount", count);
        auditLogger.write(event);
        if (count > 0) scheduler.signal();
        return new ReplayResult(batchId, count);
    }

    public static final class ReplayResult {
        private final String batchId;
        private final int taskCount;

        public ReplayResult(String batchId, int taskCount) {
            this.batchId = batchId;
            this.taskCount = taskCount;
        }

        public String getBatchId() { return batchId; }
        public int getTaskCount() { return taskCount; }
    }
}
