package com.rcjabin.notification.audit;

import java.util.Map;

public interface AuditLogger {
    void write(Map<String, Object> event);
}
