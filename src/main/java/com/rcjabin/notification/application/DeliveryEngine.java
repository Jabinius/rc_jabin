package com.rcjabin.notification.application;

import com.rcjabin.notification.audit.AuditLogger;
import com.rcjabin.notification.domain.DeliveryEvaluation;
import com.rcjabin.notification.domain.EvaluationType;
import com.rcjabin.notification.domain.FailureCategory;
import com.rcjabin.notification.domain.NotificationTask;
import com.rcjabin.notification.domain.OperationState;
import com.rcjabin.notification.domain.Scene;
import com.rcjabin.notification.domain.TaskStatus;
import com.rcjabin.notification.gateway.OutboundHttpGateway;
import com.rcjabin.notification.gateway.RawHttpResponse;
import com.rcjabin.notification.gateway.TransportException;
import com.rcjabin.notification.persistence.NotificationRepository;
import com.rcjabin.notification.provider.DeliveryPolicy;
import com.rcjabin.notification.provider.VendorAdapterRegistry;
import com.rcjabin.notification.provider.VendorNotificationAdapter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

@Component
public class DeliveryEngine {
    private static final int MAX_COMPENSATION_ATTEMPTS = 3;
    private final NotificationRepository repository;
    private final VendorAdapterRegistry registry;
    private final OutboundHttpGateway gateway;
    private final InventoryCompensationHandler compensation;
    private final SupplierFailureMonitor monitor;
    private final AuditLogger auditLogger;
    private final Clock clock;
    private final Duration lease;

    public DeliveryEngine(NotificationRepository repository, VendorAdapterRegistry registry,
                          OutboundHttpGateway gateway, InventoryCompensationHandler compensation,
                          SupplierFailureMonitor monitor, AuditLogger auditLogger, Clock clock,
                          @Value("${notification.scheduler.lease-millis:30000}") long leaseMillis) {
        this.repository = repository;
        this.registry = registry;
        this.gateway = gateway;
        this.compensation = compensation;
        this.monitor = monitor;
        this.auditLogger = auditLogger;
        this.clock = clock;
        this.lease = Duration.ofMillis(leaseMillis);
    }

    public void processCandidate(NotificationTask candidate) {
        Instant now = clock.instant();
        if (candidate.getStatus() == TaskStatus.PENDING || candidate.getStatus() == TaskStatus.RETRY_WAIT) {
            executeMutation(candidate, now);
        } else if (candidate.getStatus() == TaskStatus.DELIVERING) {
            repository.recoverExpiredDelivery(candidate, now);
        } else if (candidate.getStatus() == TaskStatus.VERIFYING) {
            executeStatusQuery(candidate, now);
        } else if (candidate.getStatus() == TaskStatus.COMPENSATING) {
            executeCompensation(candidate, now);
        }
    }

    private void executeMutation(NotificationTask candidate, Instant now) {
        VendorNotificationAdapter adapter = registry.require(candidate.getScene(), candidate.getVendor());
        if (monitor.isPaused(candidate.getVendor(), adapter.operation())) {
            repository.suspend(candidate, FailureCategory.CONFIGURATION, "供应商操作已暂停", now);
            return;
        }
        if (!repository.claimDelivery(candidate, now, now.plus(lease))) return;
        NotificationTask task = require(candidate.getId());
        try {
            RawHttpResponse response = gateway.execute(task, adapter.operation(), false, adapter.buildRequest(task));
            DeliveryEvaluation evaluation = adapter.successEvaluator().isSuccess(response)
                    ? DeliveryEvaluation.success(adapter.successEvaluator().successCode(response))
                    : adapter.failureClassifier().classify(response);
            auditDecision(task, evaluation, "DELIVERY");
            applyEvaluation(task, adapter, evaluation, response);
        } catch (TransportException transport) {
            DeliveryEvaluation evaluation = transport.isOutcomeUnknown()
                    ? DeliveryEvaluation.unknown(FailureCategory.OUTCOME_UNKNOWN, null, transport.getMessage())
                    : DeliveryEvaluation.retryable(FailureCategory.NETWORK_TRANSIENT, null, transport.getMessage());
            auditDecision(task, evaluation, "DELIVERY");
            applyEvaluation(task, adapter, evaluation, null);
        }
    }

    private void applyEvaluation(NotificationTask task, VendorNotificationAdapter adapter,
                                 DeliveryEvaluation evaluation, RawHttpResponse response) {
        Instant now = clock.instant();
        if (evaluation.getType() == EvaluationType.SUCCESS) {
            repository.markSucceeded(task, now);
            return;
        }
        if (evaluation.getType() == EvaluationType.UNKNOWN) {
            repository.scheduleVerification(task, now.plus(adapter.deliveryPolicy().getQueryDelay()),
                    evaluation.getCategory(), evaluation.getReason(), now);
            return;
        }
        if (evaluation.getCategory() == FailureCategory.AUTHENTICATION) {
            monitor.pauseImmediately(task.getVendor(), adapter.operation(), evaluation.getCategory().name());
            repository.suspend(task, evaluation.getCategory(), evaluation.getReason(), now);
            return;
        }
        if (evaluation.getType() == EvaluationType.PERMANENT) {
            permanentOutcome(task, evaluation, now);
            return;
        }
        if (task.getAttemptCount() >= adapter.deliveryPolicy().getMaxAttempts()) {
            exhaustedOutcome(task, adapter, evaluation, now);
            return;
        }
        Duration delay = retryDelay(adapter.deliveryPolicy(), task, response);
        repository.scheduleRetry(task, now.plus(delay), evaluation.getCategory(), evaluation.getReason(), now);
    }

    private void executeStatusQuery(NotificationTask candidate, Instant now) {
        VendorNotificationAdapter adapter = registry.require(candidate.getScene(), candidate.getVendor());
        if (!repository.claimVerification(candidate, now, now.plus(lease))) return;
        NotificationTask task = require(candidate.getId());
        try {
            RawHttpResponse response = gateway.execute(task, adapter.operation() + "Status", true,
                    adapter.buildStatusQuery(task));
            OperationState state = adapter.operationStatusEvaluator().evaluate(response);
            auditQueryDecision(task, state);
            applyQueryState(task, adapter, state);
        } catch (TransportException transport) {
            auditQueryDecision(task, OperationState.UNKNOWN);
            retryOrSuspendQuery(task, adapter, transport.getMessage());
        }
    }

    private void applyQueryState(NotificationTask task, VendorNotificationAdapter adapter, OperationState state) {
        Instant now = clock.instant();
        if (state == OperationState.APPLIED) {
            repository.markSucceeded(task, now);
        } else if (state == OperationState.NOT_FOUND) {
            if (task.getAttemptCount() >= adapter.deliveryPolicy().getMaxAttempts()) {
                DeliveryEvaluation exhausted = DeliveryEvaluation.retryable(FailureCategory.OUTCOME_UNKNOWN,
                        "NOT_FOUND", "供应商确认原操作未执行，调用次数已耗尽");
                exhaustedOutcome(task, adapter, exhausted, now);
            } else {
                repository.scheduleRetry(task, now.plus(adapter.deliveryPolicy().retryDelay(
                                task.getAttemptCount(), task.getDownstreamRequestId())),
                        FailureCategory.OUTCOME_UNKNOWN, "供应商确认原操作未执行", now);
            }
        } else if (state == OperationState.PROCESSING) {
            retryOrSuspendQuery(task, adapter, "供应商仍在处理");
        } else if (state == OperationState.REJECTED) {
            permanentOutcome(task, DeliveryEvaluation.permanent(FailureCategory.BUSINESS_PERMANENT,
                    "REJECTED", "供应商确认业务拒绝"), now);
        } else {
            retryOrSuspendQuery(task, adapter, "供应商查询结果未知");
        }
    }

    private void retryOrSuspendQuery(NotificationTask task, VendorNotificationAdapter adapter, String reason) {
        Instant now = clock.instant();
        if (task.getQueryAttemptCount() >= adapter.deliveryPolicy().getMaxQueryAttempts()) {
            monitor.recordFailure(task.getVendor(), adapter.operation(), FailureCategory.QUERY_UNAVAILABLE.name());
            repository.suspend(task, FailureCategory.QUERY_UNAVAILABLE, reason, now);
        } else {
            repository.scheduleVerification(task, now.plus(adapter.deliveryPolicy().getQueryDelay()),
                    FailureCategory.OUTCOME_UNKNOWN, reason, now);
        }
    }

    private void permanentOutcome(NotificationTask task, DeliveryEvaluation evaluation, Instant now) {
        if (task.getScene() == Scene.PURCHASE_INVENTORY &&
                evaluation.getCategory() == FailureCategory.BUSINESS_PERMANENT) {
            repository.markCompensating(task, evaluation.getCategory(), evaluation.getReason(), now, now);
        } else {
            repository.markPermanentFailed(task, evaluation.getCategory(), evaluation.getReason(), now);
        }
    }

    private void exhaustedOutcome(NotificationTask task, VendorNotificationAdapter adapter,
                                  DeliveryEvaluation evaluation, Instant now) {
        monitor.recordFailure(task.getVendor(), adapter.operation(), evaluation.getCategory().name());
        if (task.getScene() == Scene.PURCHASE_INVENTORY) {
            repository.markCompensating(task, evaluation.getCategory(), evaluation.getReason(), now, now);
        } else {
            repository.markRetryExhausted(task, evaluation.getCategory(), evaluation.getReason(), now);
        }
    }

    private void executeCompensation(NotificationTask candidate, Instant now) {
        if (!repository.claimCompensation(candidate, now, now.plus(lease))) return;
        NotificationTask task = require(candidate.getId());
        if (compensation.compensate(task)) {
            repository.markCompensated(task, clock.instant());
        } else if (task.getCompensationAttemptCount() >= MAX_COMPENSATION_ATTEMPTS) {
            repository.markCompensationFailed(task, "订单状态补偿失败", clock.instant());
        } else {
            repository.scheduleCompensationRetry(task, clock.instant().plusSeconds(2),
                    "订单状态补偿暂时失败", clock.instant());
        }
    }

    private Duration retryDelay(DeliveryPolicy policy, NotificationTask task, RawHttpResponse response) {
        if (response != null && response.getStatus() == 429) {
            String retryAfter = response.firstHeader("Retry-After");
            if (retryAfter != null) {
                try {
                    long seconds = Math.min(Long.parseLong(retryAfter), 60L);
                    return Duration.ofSeconds(Math.max(0L, seconds));
                } catch (NumberFormatException ignored) {
                    // Fall through to the provider policy when the header is not a delta in seconds.
                }
            }
        }
        return policy.retryDelay(task.getAttemptCount(), task.getDownstreamRequestId());
    }

    private NotificationTask require(String id) {
        return repository.findById(id).orElseThrow(() -> new IllegalStateException("通知任务不存在: " + id));
    }

    private void auditDecision(NotificationTask task, DeliveryEvaluation evaluation, String phase) {
        Map<String, Object> event = baseDecision(task, phase);
        event.put("decision", evaluation.getType().name());
        event.put("failureCategory", evaluation.getCategory() == null ? null : evaluation.getCategory().name());
        event.put("vendorCode", evaluation.getVendorCode());
        event.put("reason", evaluation.getReason());
        auditLogger.write(event);
    }

    private void auditQueryDecision(NotificationTask task, OperationState state) {
        Map<String, Object> event = baseDecision(task, "STATUS_QUERY");
        event.put("decision", state.name());
        auditLogger.write(event);
    }

    private Map<String, Object> baseDecision(NotificationTask task, String phase) {
        Map<String, Object> event = new LinkedHashMap<String, Object>();
        event.put("timestamp", clock.instant().toString());
        event.put("event", "external_api_decision");
        event.put("notificationId", task.getId());
        event.put("scene", task.getScene().name());
        event.put("vendor", task.getVendor());
        event.put("phase", phase);
        event.put("attempt", "STATUS_QUERY".equals(phase) ? task.getQueryAttemptCount() : task.getAttemptCount());
        return event;
    }
}
