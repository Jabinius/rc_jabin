package com.rcjabin.notification.domain;

import java.time.Instant;

public final class NotificationTask {
    private String id;
    private Scene scene;
    private String vendor;
    private String idempotencyKey;
    private String payloadFingerprint;
    private String downstreamRequestId;
    private String payload;
    private TaskStatus status;
    private int attemptCount;
    private int queryAttemptCount;
    private int compensationAttemptCount;
    private int maxAttempts;
    private Instant nextActionAt;
    private FailureCategory lastFailureCategory;
    private String lastError;
    private String replayBatchId;
    private long version;
    private Instant createdAt;
    private Instant updatedAt;

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public Scene getScene() { return scene; }
    public void setScene(Scene scene) { this.scene = scene; }
    public String getVendor() { return vendor; }
    public void setVendor(String vendor) { this.vendor = vendor; }
    public String getIdempotencyKey() { return idempotencyKey; }
    public void setIdempotencyKey(String idempotencyKey) { this.idempotencyKey = idempotencyKey; }
    public String getPayloadFingerprint() { return payloadFingerprint; }
    public void setPayloadFingerprint(String payloadFingerprint) { this.payloadFingerprint = payloadFingerprint; }
    public String getDownstreamRequestId() { return downstreamRequestId; }
    public void setDownstreamRequestId(String downstreamRequestId) { this.downstreamRequestId = downstreamRequestId; }
    public String getPayload() { return payload; }
    public void setPayload(String payload) { this.payload = payload; }
    public TaskStatus getStatus() { return status; }
    public void setStatus(TaskStatus status) { this.status = status; }
    public int getAttemptCount() { return attemptCount; }
    public void setAttemptCount(int attemptCount) { this.attemptCount = attemptCount; }
    public int getQueryAttemptCount() { return queryAttemptCount; }
    public void setQueryAttemptCount(int queryAttemptCount) { this.queryAttemptCount = queryAttemptCount; }
    public int getCompensationAttemptCount() { return compensationAttemptCount; }
    public void setCompensationAttemptCount(int compensationAttemptCount) { this.compensationAttemptCount = compensationAttemptCount; }
    public int getMaxAttempts() { return maxAttempts; }
    public void setMaxAttempts(int maxAttempts) { this.maxAttempts = maxAttempts; }
    public Instant getNextActionAt() { return nextActionAt; }
    public void setNextActionAt(Instant nextActionAt) { this.nextActionAt = nextActionAt; }
    public FailureCategory getLastFailureCategory() { return lastFailureCategory; }
    public void setLastFailureCategory(FailureCategory lastFailureCategory) { this.lastFailureCategory = lastFailureCategory; }
    public String getLastError() { return lastError; }
    public void setLastError(String lastError) { this.lastError = lastError; }
    public String getReplayBatchId() { return replayBatchId; }
    public void setReplayBatchId(String replayBatchId) { this.replayBatchId = replayBatchId; }
    public long getVersion() { return version; }
    public void setVersion(long version) { this.version = version; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
}
