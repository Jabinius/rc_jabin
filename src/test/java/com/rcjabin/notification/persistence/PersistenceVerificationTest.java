package com.rcjabin.notification.persistence;

import com.rcjabin.notification.domain.AcceptResult;
import com.rcjabin.notification.domain.IdempotencyConflictException;
import com.rcjabin.notification.domain.NotificationCommand;
import com.rcjabin.notification.domain.NotificationTask;
import com.rcjabin.notification.domain.Scene;
import com.rcjabin.notification.domain.TaskStatus;
import com.rcjabin.notification.support.CaseEvidence;
import com.rcjabin.notification.support.EvidenceContext;
import com.rcjabin.notification.support.EvidenceTest;
import com.rcjabin.notification.support.TestData;
import com.rcjabin.notification.support.TestDatabase;
import org.junit.jupiter.api.Test;

import java.sql.Timestamp;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.*;

class PersistenceVerificationTest extends EvidenceTest {

    @Test
    @CaseEvidence(id = "ACCEPT-VALID", requirements = {"R-ACCEPT", "R-PERSIST"}, scenario = "acceptance",
            given = "合法广告通知", expected = "任务在返回前持久化为 PENDING 并带有调度时间")
    void acceptsAndPersistsValidTask() {
        try (TestDatabase db = new TestDatabase()) {
            Instant now = Instant.parse("2026-07-14T02:00:00Z");
            NotificationCommand command = TestData.command(Scene.USER_REGISTERED_FROM_AD, "ad-demo", "ad:1");
            AcceptResult result = db.notifications.createOrGet(command, "{\"userId\":\"USER-1\"}", "fp-1", 5, now);
            NotificationTask task = db.notifications.findById(result.getNotificationId()).get();
            EvidenceContext.actual("created", result.isCreated());
            EvidenceContext.actual("status", task.getStatus().name());
            EvidenceContext.actual("nextActionAt", task.getNextActionAt().toString());
            assertTrue(result.isCreated());
            assertEquals(TaskStatus.PENDING, task.getStatus());
            assertEquals(now, task.getNextActionAt());
        }
    }

    @Test
    @CaseEvidence(id = "ACCEPT-DUPLICATE-SAME", requirements = {"R-IDEMPOTENCY"}, scenario = "acceptance",
            given = "同一幂等键和相同 Payload 提交两次", expected = "返回原任务且数据库只有一条记录")
    void duplicateSamePayloadReturnsOriginalTask() {
        try (TestDatabase db = new TestDatabase()) {
            Instant now = Instant.parse("2026-07-14T02:00:00Z");
            NotificationCommand command = TestData.command(Scene.USER_REGISTERED_FROM_AD, "ad-demo", "ad:dup");
            AcceptResult first = db.notifications.createOrGet(command, "{}", "same", 5, now);
            AcceptResult second = db.notifications.createOrGet(command, "{}", "same", 5, now.plusSeconds(1));
            Integer count = db.jdbc.queryForObject("SELECT COUNT(*) FROM notification_task", Integer.class);
            EvidenceContext.actual("sameNotificationId", first.getNotificationId().equals(second.getNotificationId()));
            EvidenceContext.actual("rowCount", count);
            assertEquals(first.getNotificationId(), second.getNotificationId());
            assertFalse(second.isCreated());
            assertEquals(1, count.intValue());
        }
    }

    @Test
    @CaseEvidence(id = "ACCEPT-DUPLICATE-CONFLICT", requirements = {"R-IDEMPOTENCY"}, scenario = "acceptance",
            given = "同一幂等键携带不同 Payload 指纹", expected = "抛出幂等冲突且不创建新任务")
    void duplicateDifferentPayloadConflicts() {
        try (TestDatabase db = new TestDatabase()) {
            Instant now = Instant.parse("2026-07-14T02:00:00Z");
            NotificationCommand command = TestData.command(Scene.USER_REGISTERED_FROM_AD, "ad-demo", "ad:conflict");
            db.notifications.createOrGet(command, "{\"v\":1}", "fp-1", 5, now);
            IdempotencyConflictException error = assertThrows(IdempotencyConflictException.class,
                    () -> db.notifications.createOrGet(command, "{\"v\":2}", "fp-2", 5, now));
            Integer count = db.jdbc.queryForObject("SELECT COUNT(*) FROM notification_task", Integer.class);
            EvidenceContext.actual("errorType", error.getClass().getSimpleName());
            EvidenceContext.actual("rowCount", count);
            assertEquals(1, count.intValue());
        }
    }

    @Test
    @CaseEvidence(id = "ACCEPT-CONCURRENT", requirements = {"R-IDEMPOTENCY", "R-CONCURRENCY"}, scenario = "acceptance",
            given = "两个线程同时提交相同业务事件", expected = "唯一索引收敛为一个任务")
    void concurrentDuplicateCreatesOneTask() throws Exception {
        try (TestDatabase db = new TestDatabase()) {
            Instant now = Instant.parse("2026-07-14T02:00:00Z");
            NotificationCommand command = TestData.command(Scene.USER_REGISTERED_FROM_AD, "ad-demo", "ad:concurrent");
            ExecutorService executor = Executors.newFixedThreadPool(2);
            CountDownLatch start = new CountDownLatch(1);
            List<Future<AcceptResult>> futures = new ArrayList<Future<AcceptResult>>();
            for (int i = 0; i < 2; i++) {
                futures.add(executor.submit(() -> {
                    start.await();
                    return db.notifications.createOrGet(command, "{}", "same", 5, now);
                }));
            }
            start.countDown();
            AcceptResult one = futures.get(0).get();
            AcceptResult two = futures.get(1).get();
            executor.shutdownNow();
            Integer count = db.jdbc.queryForObject("SELECT COUNT(*) FROM notification_task", Integer.class);
            EvidenceContext.actual("sameNotificationId", one.getNotificationId().equals(two.getNotificationId()));
            EvidenceContext.actual("rowCount", count);
            assertEquals(one.getNotificationId(), two.getNotificationId());
            assertEquals(1, count.intValue());
        }
    }

    @Test
    @CaseEvidence(id = "SCHEDULE-DUE-ONLY", requirements = {"R-SCHEDULER-INDEX"}, scenario = "scheduler",
            given = "1000 个未来任务和 3 个到期任务", expected = "固定批次查询只返回到期任务并按时间和 ID 排序")
    void dueQueryDoesNotReadFutureTasks() {
        try (TestDatabase db = new TestDatabase()) {
            Instant now = Instant.parse("2026-07-14T02:00:00Z");
            for (int i = 0; i < 1003; i++) {
                NotificationCommand command = TestData.command(Scene.USER_REGISTERED_FROM_AD, "ad-demo", "bulk:" + i);
                AcceptResult accepted = db.notifications.createOrGet(command, "{}", "fp:" + i, 5, now);
                Instant action = i < 3 ? now.minusSeconds(3 - i) : now.plusSeconds(3600 + i);
                db.jdbc.update("UPDATE notification_task SET next_action_at = ? WHERE id = ?",
                        Timestamp.from(action), accepted.getNotificationId());
            }
            List<NotificationTask> due = db.notifications.findDue(now, 100);
            EvidenceContext.actual("dueCount", due.size());
            EvidenceContext.actual("firstAction", due.get(0).getNextActionAt().toString());
            assertEquals(3, due.size());
            assertTrue(due.get(0).getNextActionAt().compareTo(due.get(1).getNextActionAt()) <= 0);
            assertTrue(due.stream().allMatch(task -> !task.getNextActionAt().isAfter(now)));
        }
    }

    @Test
    @CaseEvidence(id = "SCHEDULE-INDEX-PLAN", requirements = {"R-SCHEDULER-INDEX"}, scenario = "scheduler",
            given = "执行到期和最近任务 EXPLAIN", expected = "两个计划均使用 idx_notification_task_next_action")
    void schedulerQueriesUseTimeIndex() throws Exception {
        try (TestDatabase db = new TestDatabase()) {
            Instant now = Instant.parse("2026-07-14T02:00:00Z");
            String duePlan = db.notifications.explainDueQuery(now, 100);
            String nextPlan = db.notifications.explainNextQuery(now);
            EvidenceContext.actual("duePlan", duePlan);
            EvidenceContext.actual("nextPlan", nextPlan);
            Files.createDirectories(Paths.get("REPORT/evidence"));
            Files.write(Paths.get("REPORT/evidence/sql-explain.txt"),
                    ("DUE QUERY\n" + duePlan + "\n\nNEXT QUERY\n" + nextPlan + "\n").getBytes(StandardCharsets.UTF_8),
                    StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
            assertTrue(duePlan.toUpperCase().contains("IDX_NOTIFICATION_TASK_NEXT_ACTION"));
            assertTrue(nextPlan.toUpperCase().contains("IDX_NOTIFICATION_TASK_NEXT_ACTION"));
        }
    }
}
