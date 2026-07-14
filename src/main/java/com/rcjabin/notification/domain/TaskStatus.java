package com.rcjabin.notification.domain;

public enum TaskStatus {
    PENDING,
    DELIVERING,
    RETRY_WAIT,
    VERIFYING,
    SUSPENDED,
    RETRY_EXHAUSTED,
    PERMANENT_FAILED,
    COMPENSATING,
    COMPENSATED,
    COMPENSATION_FAILED,
    SUCCEEDED
}
