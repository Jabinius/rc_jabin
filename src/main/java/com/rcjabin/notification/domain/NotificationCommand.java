package com.rcjabin.notification.domain;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

public final class NotificationCommand {
    private Scene scene;
    private String vendor;
    private String idempotencyKey;
    private Instant occurredAt;
    private Map<String, Object> payload = new LinkedHashMap<String, Object>();

    public Scene getScene() { return scene; }
    public void setScene(Scene scene) { this.scene = scene; }
    public String getVendor() { return vendor; }
    public void setVendor(String vendor) { this.vendor = vendor; }
    public String getIdempotencyKey() { return idempotencyKey; }
    public void setIdempotencyKey(String idempotencyKey) { this.idempotencyKey = idempotencyKey; }
    public Instant getOccurredAt() { return occurredAt; }
    public void setOccurredAt(Instant occurredAt) { this.occurredAt = occurredAt; }
    public Map<String, Object> getPayload() { return payload; }
    public void setPayload(Map<String, Object> payload) { this.payload = payload; }
}
