package com.rcjabin.notification.domain;

public final class AcceptResult {
    private final String notificationId;
    private final TaskStatus status;
    private final boolean created;

    public AcceptResult(String notificationId, TaskStatus status, boolean created) {
        this.notificationId = notificationId;
        this.status = status;
        this.created = created;
    }

    public String getNotificationId() { return notificationId; }
    public TaskStatus getStatus() { return status; }
    public boolean isCreated() { return created; }
}
