package com.rcjabin.notification.support;

import com.rcjabin.notification.audit.AuditLogger;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class InMemoryAuditLogger implements AuditLogger {
    private final List<Map<String, Object>> events = new ArrayList<Map<String, Object>>();

    @Override
    public synchronized void write(Map<String, Object> event) {
        events.add(new LinkedHashMap<String, Object>(event));
    }

    public synchronized List<Map<String, Object>> events() {
        return new ArrayList<Map<String, Object>>(events);
    }
}
