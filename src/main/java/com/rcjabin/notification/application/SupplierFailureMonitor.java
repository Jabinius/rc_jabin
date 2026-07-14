package com.rcjabin.notification.application;

import com.rcjabin.notification.audit.AuditLogger;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

@Component
public class SupplierFailureMonitor {
    private static final int PAUSE_THRESHOLD = 3;
    private final Map<String, AtomicInteger> failures = new ConcurrentHashMap<String, AtomicInteger>();
    private final Map<String, Boolean> paused = new ConcurrentHashMap<String, Boolean>();
    private final AuditLogger auditLogger;
    private final Clock clock;

    public SupplierFailureMonitor(AuditLogger auditLogger, Clock clock) {
        this.auditLogger = auditLogger;
        this.clock = clock;
    }

    public boolean recordFailure(String vendor, String operation, String category) {
        String key = key(vendor, operation);
        AtomicInteger counter = failures.computeIfAbsent(key, ignored -> new AtomicInteger());
        int count = counter.incrementAndGet();
        if (count >= PAUSE_THRESHOLD && !Boolean.TRUE.equals(paused.put(key, Boolean.TRUE))) {
            audit("supplier_operation_paused", vendor, operation, category, count);
        }
        return isPaused(vendor, operation);
    }

    public boolean isPaused(String vendor, String operation) {
        return Boolean.TRUE.equals(paused.get(key(vendor, operation)));
    }

    public void pauseImmediately(String vendor, String operation, String category) {
        String key = key(vendor, operation);
        paused.put(key, Boolean.TRUE);
        int count = failures.computeIfAbsent(key, ignored -> new AtomicInteger()).incrementAndGet();
        audit("supplier_operation_paused", vendor, operation, category, count);
    }

    public void recover(String vendor, String operation) {
        String key = key(vendor, operation);
        paused.remove(key);
        failures.remove(key);
        audit("supplier_operation_recovered", vendor, operation, "RECOVERED", 0);
    }

    private void audit(String eventName, String vendor, String operation, String category, int count) {
        Map<String, Object> event = new LinkedHashMap<String, Object>();
        event.put("timestamp", clock.instant().toString());
        event.put("event", eventName);
        event.put("vendor", vendor);
        event.put("operation", operation);
        event.put("failureCategory", category);
        event.put("failureCount", count);
        auditLogger.write(event);
    }

    private static String key(String vendor, String operation) {
        return vendor + ":" + operation;
    }
}
