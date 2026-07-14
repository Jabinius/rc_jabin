package com.rcjabin.notification.persistence;

import com.rcjabin.notification.domain.AcceptResult;
import com.rcjabin.notification.domain.FailureCategory;
import com.rcjabin.notification.domain.NotificationCommand;
import com.rcjabin.notification.domain.NotificationTask;
import com.rcjabin.notification.domain.TaskStatus;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface NotificationRepository {
    AcceptResult createOrGet(NotificationCommand command, String payloadJson, String fingerprint,
                             int maxAttempts, Instant now);
    Optional<NotificationTask> findById(String id);
    List<NotificationTask> findDue(Instant now, int limit);
    Optional<Instant> findNextFuture(Instant now);
    boolean claimDelivery(NotificationTask task, Instant now, Instant leaseUntil);
    boolean claimVerification(NotificationTask task, Instant now, Instant leaseUntil);
    boolean claimCompensation(NotificationTask task, Instant now, Instant leaseUntil);
    boolean recoverExpiredDelivery(NotificationTask task, Instant now);
    boolean markSucceeded(NotificationTask task, Instant now);
    boolean scheduleRetry(NotificationTask task, Instant nextActionAt, FailureCategory category, String error, Instant now);
    boolean scheduleVerification(NotificationTask task, Instant nextActionAt, FailureCategory category, String error, Instant now);
    boolean markPermanentFailed(NotificationTask task, FailureCategory category, String error, Instant now);
    boolean markRetryExhausted(NotificationTask task, FailureCategory category, String error, Instant now);
    boolean markCompensating(NotificationTask task, FailureCategory category, String error, Instant nextActionAt, Instant now);
    boolean markCompensated(NotificationTask task, Instant now);
    boolean markCompensationFailed(NotificationTask task, String error, Instant now);
    boolean scheduleCompensationRetry(NotificationTask task, Instant nextActionAt, String error, Instant now);
    boolean suspend(NotificationTask task, FailureCategory category, String error, Instant now);
    int bulkReplay(String vendor, TaskStatus status, Instant from, Instant to, String replayBatchId, Instant now);
    String explainDueQuery(Instant now, int limit);
    String explainNextQuery(Instant now);
}
