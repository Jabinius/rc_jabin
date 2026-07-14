package com.rcjabin.notification.scheduler;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rcjabin.notification.application.BatchReplayService;
import com.rcjabin.notification.application.SupplierFailureMonitor;
import com.rcjabin.notification.domain.AcceptResult;
import com.rcjabin.notification.domain.NotificationCommand;
import com.rcjabin.notification.domain.NotificationTask;
import com.rcjabin.notification.domain.Scene;
import com.rcjabin.notification.domain.TaskStatus;
import com.rcjabin.notification.support.CaseEvidence;
import com.rcjabin.notification.support.EvidenceContext;
import com.rcjabin.notification.support.EvidenceTest;
import com.rcjabin.notification.support.InMemoryAuditLogger;
import com.rcjabin.notification.support.MutableClock;
import com.rcjabin.notification.support.TestData;
import com.rcjabin.notification.support.TestDatabase;
import org.junit.jupiter.api.Test;

import java.sql.Timestamp;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;

class SchedulerAndGovernanceVerificationTest extends EvidenceTest {

    @Test
    @CaseEvidence(id = "SCHEDULE-CONCURRENT-CLAIM", requirements = {"R-CONCURRENCY", "R-SCHEDULER"}, scenario = "scheduler",
            given = "两个工作线程持有同一候选任务版本", expected = "只有一个条件更新领取成功")
    void optimisticClaimAllowsSingleOwner() {
        try (TestDatabase db = new TestDatabase()) {
            Instant now = Instant.parse("2026-07-14T02:00:00Z");
            NotificationCommand command = TestData.command(Scene.USER_REGISTERED_FROM_AD, "ad-demo", "claim:1");
            AcceptResult accepted = db.notifications.createOrGet(command, "{}", "fp", 5, now);
            NotificationTask sameCandidate = db.notifications.findById(accepted.getNotificationId()).get();
            boolean first = db.notifications.claimDelivery(sameCandidate, now, now.plusSeconds(30));
            boolean second = db.notifications.claimDelivery(sameCandidate, now, now.plusSeconds(30));
            EvidenceContext.actual("firstClaim", first);
            EvidenceContext.actual("secondClaim", second);
            assertTrue(first);
            assertFalse(second);
        }
    }

    @Test
    @CaseEvidence(id = "SCHEDULE-BATCH-DRAIN", requirements = {"R-SCHEDULER"}, scenario = "scheduler",
            given = "205 个到期任务，批次大小 100", expected = "按 100、100、5 三批读取，无 OFFSET 且无遗漏")
    void fixedBatchesDrainAllDueTasks() {
        try (TestDatabase db = new TestDatabase()) {
            Instant now = Instant.parse("2026-07-14T02:00:00Z");
            int[] sizes = new int[3];
            for (int i = 0; i < 205; i++) {
                NotificationCommand command = TestData.command(Scene.USER_REGISTERED_FROM_AD, "ad-demo", "drain:" + i);
                db.notifications.createOrGet(command, "{}", "fp:" + i, 5, now);
            }
            for (int batch = 0; batch < 3; batch++) {
                java.util.List<NotificationTask> due = db.notifications.findDue(now, 100);
                sizes[batch] = due.size();
                for (NotificationTask task : due) {
                    db.jdbc.update("UPDATE notification_task SET next_action_at = NULL, status = 'SUCCEEDED' WHERE id = ?",
                            task.getId());
                }
            }
            EvidenceContext.actual("batch1", sizes[0]);
            EvidenceContext.actual("batch2", sizes[1]);
            EvidenceContext.actual("batch3", sizes[2]);
            assertArrayEquals(new int[]{100, 100, 5}, sizes);
        }
    }

    @Test
    @CaseEvidence(id = "GOVERNANCE-PAUSE", requirements = {"R-ALERT", "R-GOVERNANCE"}, scenario = "governance",
            given = "同一供应商操作连续发生三次系统性失败", expected = "操作暂停并只产生聚合暂停事件")
    void thresholdPausesSupplierOperation() {
        InMemoryAuditLogger audit = new InMemoryAuditLogger();
        MutableClock clock = new MutableClock(Instant.parse("2026-07-14T02:00:00Z"));
        SupplierFailureMonitor monitor = new SupplierFailureMonitor(audit, clock);
        monitor.recordFailure("ad-demo", "registerConversion", "HTTP_TRANSIENT");
        monitor.recordFailure("ad-demo", "registerConversion", "HTTP_TRANSIENT");
        monitor.recordFailure("ad-demo", "registerConversion", "HTTP_TRANSIENT");
        long pauseEvents = audit.events().stream()
                .filter(event -> "supplier_operation_paused".equals(event.get("event"))).count();
        EvidenceContext.actual("paused", monitor.isPaused("ad-demo", "registerConversion"));
        EvidenceContext.actual("pauseEvents", pauseEvents);
        assertTrue(monitor.isPaused("ad-demo", "registerConversion"));
        assertEquals(1L, pauseEvents);
    }

    @Test
    @CaseEvidence(id = "GOVERNANCE-BULK-REPLAY", requirements = {"R-BULK-REPLAY", "R-IDEMPOTENCY"}, scenario = "governance",
            given = "三个广告失败任务在故障修复后批量重放", expected = "全部进入 RETRY_WAIT，幂等键不变并记录批次号")
    void bulkReplayReschedulesMatchingTasks() {
        try (TestDatabase db = new TestDatabase()) {
            Instant now = Instant.parse("2026-07-14T02:00:00Z");
            for (int i = 0; i < 3; i++) {
                NotificationCommand command = TestData.command(Scene.USER_REGISTERED_FROM_AD, "ad-demo", "replay:" + i);
                AcceptResult result = db.notifications.createOrGet(command, "{}", "fp:" + i, 5, now);
                db.jdbc.update("UPDATE notification_task SET status = 'RETRY_EXHAUSTED', next_action_at = NULL WHERE id = ?",
                        result.getNotificationId());
            }
            InMemoryAuditLogger audit = new InMemoryAuditLogger();
            MutableClock clock = new MutableClock(now.plusSeconds(60));
            SupplierFailureMonitor monitor = new SupplierFailureMonitor(audit, clock);
            final int[] signals = {0};
            BatchReplayService service = new BatchReplayService(db.notifications, () -> signals[0]++, monitor, audit, clock);
            BatchReplayService.ReplayResult replay = service.replay("ad-demo", "registerConversion",
                    TaskStatus.RETRY_EXHAUSTED, now.minusSeconds(1), now.plusSeconds(120));
            Integer count = db.jdbc.queryForObject("SELECT COUNT(*) FROM notification_task WHERE status = 'RETRY_WAIT'", Integer.class);
            Integer keyCount = db.jdbc.queryForObject("SELECT COUNT(DISTINCT idempotency_key) FROM notification_task", Integer.class);
            EvidenceContext.actual("replayed", replay.getTaskCount());
            EvidenceContext.actual("retryWaitCount", count);
            EvidenceContext.actual("idempotencyKeyCount", keyCount);
            EvidenceContext.actual("signals", signals[0]);
            assertEquals(3, replay.getTaskCount());
            assertEquals(3, count.intValue());
            assertEquals(3, keyCount.intValue());
            assertEquals(1, signals[0]);
        }
    }
}
