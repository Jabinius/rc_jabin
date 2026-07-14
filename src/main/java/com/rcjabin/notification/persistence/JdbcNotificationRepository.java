package com.rcjabin.notification.persistence;

import com.rcjabin.notification.domain.AcceptResult;
import com.rcjabin.notification.domain.FailureCategory;
import com.rcjabin.notification.domain.IdempotencyConflictException;
import com.rcjabin.notification.domain.NotificationCommand;
import com.rcjabin.notification.domain.NotificationTask;
import com.rcjabin.notification.domain.Scene;
import com.rcjabin.notification.domain.TaskStatus;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class JdbcNotificationRepository implements NotificationRepository {
    private static final String COLUMNS = "id, scene, vendor, idempotency_key, payload_fingerprint, " +
            "downstream_request_id, payload, status, attempt_count, query_attempt_count, compensation_attempt_count, max_attempts, " +
            "next_action_at, last_failure_category, last_error, replay_batch_id, version, created_at, updated_at";

    private final JdbcTemplate jdbc;
    private final RowMapper<NotificationTask> rowMapper = new TaskRowMapper();

    public JdbcNotificationRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional
    public AcceptResult createOrGet(NotificationCommand command, String payloadJson, String fingerprint,
                                    int maxAttempts, Instant now) {
        String id = UUID.randomUUID().toString();
        try {
            jdbc.update("INSERT INTO notification_task (" + COLUMNS + ") VALUES " +
                            "(?, ?, ?, ?, ?, ?, ?, ?, 0, 0, 0, ?, ?, NULL, NULL, NULL, 0, ?, ?)",
                    id, command.getScene().name(), command.getVendor(), command.getIdempotencyKey(), fingerprint,
                    command.getIdempotencyKey(), payloadJson, TaskStatus.PENDING.name(), maxAttempts,
                    timestamp(now), timestamp(now), timestamp(now));
            return new AcceptResult(id, TaskStatus.PENDING, true);
        } catch (DuplicateKeyException duplicate) {
            NotificationTask existing = findByIdempotencyKey(command.getIdempotencyKey())
                    .orElseThrow(() -> duplicate);
            if (!fingerprint.equals(existing.getPayloadFingerprint())) {
                throw new IdempotencyConflictException("同一幂等键对应不同的业务载荷");
            }
            return new AcceptResult(existing.getId(), existing.getStatus(), false);
        }
    }

    private Optional<NotificationTask> findByIdempotencyKey(String key) {
        List<NotificationTask> rows = jdbc.query("SELECT " + COLUMNS +
                " FROM notification_task WHERE idempotency_key = ?", rowMapper, key);
        return rows.isEmpty() ? Optional.<NotificationTask>empty() : Optional.of(rows.get(0));
    }

    @Override
    public Optional<NotificationTask> findById(String id) {
        List<NotificationTask> rows = jdbc.query("SELECT " + COLUMNS +
                " FROM notification_task WHERE id = ?", rowMapper, id);
        return rows.isEmpty() ? Optional.<NotificationTask>empty() : Optional.of(rows.get(0));
    }

    @Override
    public List<NotificationTask> findDue(Instant now, int limit) {
        return jdbc.query("SELECT " + COLUMNS + " FROM notification_task " +
                        "WHERE next_action_at <= ? ORDER BY next_action_at, id LIMIT ?",
                rowMapper, timestamp(now), limit);
    }

    @Override
    public Optional<Instant> findNextFuture(Instant now) {
        List<Timestamp> values = jdbc.query("SELECT next_action_at FROM notification_task " +
                        "WHERE next_action_at > ? ORDER BY next_action_at, id LIMIT 1",
                (rs, rowNum) -> rs.getTimestamp(1), timestamp(now));
        return values.isEmpty() ? Optional.<Instant>empty() : Optional.of(values.get(0).toInstant());
    }

    @Override
    public boolean claimDelivery(NotificationTask task, Instant now, Instant leaseUntil) {
        int count = jdbc.update("UPDATE notification_task SET status = ?, attempt_count = attempt_count + 1, " +
                        "next_action_at = ?, version = version + 1, updated_at = ? " +
                        "WHERE id = ? AND version = ? AND status IN (?, ?) AND next_action_at <= ?",
                TaskStatus.DELIVERING.name(), timestamp(leaseUntil), timestamp(now), task.getId(), task.getVersion(),
                TaskStatus.PENDING.name(), TaskStatus.RETRY_WAIT.name(), timestamp(now));
        return count == 1;
    }

    @Override
    public boolean claimVerification(NotificationTask task, Instant now, Instant leaseUntil) {
        int count = jdbc.update("UPDATE notification_task SET query_attempt_count = query_attempt_count + 1, " +
                        "next_action_at = ?, version = version + 1, updated_at = ? " +
                        "WHERE id = ? AND version = ? AND status = ? AND next_action_at <= ?",
                timestamp(leaseUntil), timestamp(now), task.getId(), task.getVersion(),
                TaskStatus.VERIFYING.name(), timestamp(now));
        return count == 1;
    }

    @Override
    public boolean claimCompensation(NotificationTask task, Instant now, Instant leaseUntil) {
        int count = jdbc.update("UPDATE notification_task SET compensation_attempt_count = compensation_attempt_count + 1, " +
                        "next_action_at = ?, version = version + 1, updated_at = ? " +
                        "WHERE id = ? AND version = ? AND status = ? AND next_action_at <= ?",
                timestamp(leaseUntil), timestamp(now), task.getId(), task.getVersion(),
                TaskStatus.COMPENSATING.name(), timestamp(now));
        return count == 1;
    }

    @Override
    public boolean recoverExpiredDelivery(NotificationTask task, Instant now) {
        return transition(task, TaskStatus.DELIVERING, TaskStatus.VERIFYING, now,
                FailureCategory.OUTCOME_UNKNOWN, "执行租约到期，需要查询供应商结果", now);
    }

    @Override
    public boolean markSucceeded(NotificationTask task, Instant now) {
        return transition(task, task.getStatus(), TaskStatus.SUCCEEDED, null, null, null, now);
    }

    @Override
    public boolean scheduleRetry(NotificationTask task, Instant nextActionAt, FailureCategory category, String error, Instant now) {
        return transition(task, task.getStatus(), TaskStatus.RETRY_WAIT, nextActionAt, category, error, now);
    }

    @Override
    public boolean scheduleVerification(NotificationTask task, Instant nextActionAt, FailureCategory category, String error, Instant now) {
        return transition(task, task.getStatus(), TaskStatus.VERIFYING, nextActionAt, category, error, now);
    }

    @Override
    public boolean markPermanentFailed(NotificationTask task, FailureCategory category, String error, Instant now) {
        return transition(task, task.getStatus(), TaskStatus.PERMANENT_FAILED, null, category, error, now);
    }

    @Override
    public boolean markRetryExhausted(NotificationTask task, FailureCategory category, String error, Instant now) {
        return transition(task, task.getStatus(), TaskStatus.RETRY_EXHAUSTED, null, category, error, now);
    }

    @Override
    public boolean markCompensating(NotificationTask task, FailureCategory category, String error,
                                    Instant nextActionAt, Instant now) {
        return transition(task, task.getStatus(), TaskStatus.COMPENSATING, nextActionAt, category, error, now);
    }

    @Override
    public boolean markCompensated(NotificationTask task, Instant now) {
        return transition(task, task.getStatus(), TaskStatus.COMPENSATED, null, null, null, now);
    }

    @Override
    public boolean markCompensationFailed(NotificationTask task, String error, Instant now) {
        return transition(task, task.getStatus(), TaskStatus.COMPENSATION_FAILED, null,
                FailureCategory.BUSINESS_PERMANENT, error, now);
    }

    @Override
    public boolean scheduleCompensationRetry(NotificationTask task, Instant nextActionAt, String error, Instant now) {
        return transition(task, task.getStatus(), TaskStatus.COMPENSATING, nextActionAt,
                FailureCategory.BUSINESS_TRANSIENT, error, now);
    }

    @Override
    public boolean suspend(NotificationTask task, FailureCategory category, String error, Instant now) {
        return transition(task, task.getStatus(), TaskStatus.SUSPENDED, null, category, error, now);
    }

    private boolean transition(NotificationTask task, TaskStatus expected, TaskStatus target, Instant nextAction,
                               FailureCategory category, String error, Instant now) {
        int count = jdbc.update("UPDATE notification_task SET status = ?, next_action_at = ?, " +
                        "last_failure_category = ?, last_error = ?, version = version + 1, updated_at = ? " +
                        "WHERE id = ? AND version = ? AND status = ?",
                target.name(), timestamp(nextAction), category == null ? null : category.name(), truncate(error),
                timestamp(now), task.getId(), task.getVersion(), expected.name());
        return count == 1;
    }

    @Override
    public int bulkReplay(String vendor, TaskStatus status, Instant from, Instant to, String replayBatchId, Instant now) {
        return jdbc.update("UPDATE notification_task SET status = ?, next_action_at = ?, replay_batch_id = ?, " +
                        "version = version + 1, updated_at = ? WHERE vendor = ? AND status = ? " +
                        "AND updated_at >= ? AND updated_at < ?",
                TaskStatus.RETRY_WAIT.name(), timestamp(now), replayBatchId, timestamp(now), vendor, status.name(),
                timestamp(from), timestamp(to));
    }

    @Override
    public String explainDueQuery(Instant now, int limit) {
        List<String> plans = jdbc.query("EXPLAIN SELECT id, status, version, next_action_at FROM notification_task " +
                        "WHERE next_action_at <= ? ORDER BY next_action_at, id LIMIT ?",
                (rs, rowNum) -> rs.getString(1), timestamp(now), limit);
        return plans.isEmpty() ? "" : plans.get(0);
    }

    @Override
    public String explainNextQuery(Instant now) {
        List<String> plans = jdbc.query("EXPLAIN SELECT next_action_at FROM notification_task " +
                        "WHERE next_action_at > ? ORDER BY next_action_at, id LIMIT 1",
                (rs, rowNum) -> rs.getString(1), timestamp(now));
        return plans.isEmpty() ? "" : plans.get(0);
    }

    private static Timestamp timestamp(Instant value) {
        return value == null ? null : Timestamp.from(value);
    }

    private static String truncate(String value) {
        if (value == null || value.length() <= 1000) {
            return value;
        }
        return value.substring(0, 1000);
    }

    private static final class TaskRowMapper implements RowMapper<NotificationTask> {
        @Override
        public NotificationTask mapRow(ResultSet rs, int rowNum) throws SQLException {
            NotificationTask task = new NotificationTask();
            task.setId(rs.getString("id"));
            task.setScene(Scene.valueOf(rs.getString("scene")));
            task.setVendor(rs.getString("vendor"));
            task.setIdempotencyKey(rs.getString("idempotency_key"));
            task.setPayloadFingerprint(rs.getString("payload_fingerprint"));
            task.setDownstreamRequestId(rs.getString("downstream_request_id"));
            task.setPayload(rs.getString("payload"));
            task.setStatus(TaskStatus.valueOf(rs.getString("status")));
            task.setAttemptCount(rs.getInt("attempt_count"));
            task.setQueryAttemptCount(rs.getInt("query_attempt_count"));
            task.setCompensationAttemptCount(rs.getInt("compensation_attempt_count"));
            task.setMaxAttempts(rs.getInt("max_attempts"));
            Timestamp next = rs.getTimestamp("next_action_at");
            task.setNextActionAt(next == null ? null : next.toInstant());
            String category = rs.getString("last_failure_category");
            task.setLastFailureCategory(category == null ? null : FailureCategory.valueOf(category));
            task.setLastError(rs.getString("last_error"));
            task.setReplayBatchId(rs.getString("replay_batch_id"));
            task.setVersion(rs.getLong("version"));
            task.setCreatedAt(rs.getTimestamp("created_at").toInstant());
            task.setUpdatedAt(rs.getTimestamp("updated_at").toInstant());
            return task;
        }
    }
}
