package com.rcjabin.notification.application;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rcjabin.notification.audit.AuditLogger;
import com.rcjabin.notification.domain.NotificationTask;
import com.rcjabin.notification.persistence.OrderRepository;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Map;

@Component
public class InventoryCompensationHandler {
    private final OrderRepository orders;
    private final ObjectMapper mapper;
    private final AuditLogger auditLogger;
    private final Clock clock;

    public InventoryCompensationHandler(OrderRepository orders, ObjectMapper mapper,
                                        AuditLogger auditLogger, Clock clock) {
        this.orders = orders;
        this.mapper = mapper;
        this.auditLogger = auditLogger;
        this.clock = clock;
    }

    public boolean compensate(NotificationTask task) {
        try {
            Map<String, Object> payload = mapper.readValue(task.getPayload(),
                    new TypeReference<Map<String, Object>>() {});
            String orderId = String.valueOf(payload.get("orderId"));
            String compensationKey = "inventory-failed:" + task.getId();
            boolean success = orders.markInventoryFailed(orderId, task.getLastError(), compensationKey, clock.instant());
            Map<String, Object> event = new LinkedHashMap<String, Object>();
            event.put("timestamp", clock.instant().toString());
            event.put("event", "inventory_order_compensation");
            event.put("notificationId", task.getId());
            event.put("orderId", orderId);
            event.put("compensationKey", compensationKey);
            event.put("result", success ? "SUCCESS" : "FAILURE");
            auditLogger.write(event);
            return success;
        } catch (Exception error) {
            return false;
        }
    }
}
