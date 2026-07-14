package com.rcjabin.notification.application;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rcjabin.notification.domain.AcceptResult;
import com.rcjabin.notification.domain.NotificationCommand;
import com.rcjabin.notification.domain.NotificationTask;
import com.rcjabin.notification.domain.Scene;
import com.rcjabin.notification.domain.TaskStatus;
import com.rcjabin.notification.gateway.TransportException;
import com.rcjabin.notification.provider.AdNotificationAdapter;
import com.rcjabin.notification.provider.CrmNotificationAdapter;
import com.rcjabin.notification.provider.InventoryNotificationAdapter;
import com.rcjabin.notification.provider.VendorAdapterRegistry;
import com.rcjabin.notification.support.CaseEvidence;
import com.rcjabin.notification.support.EvidenceContext;
import com.rcjabin.notification.support.EvidenceTest;
import com.rcjabin.notification.support.InMemoryAuditLogger;
import com.rcjabin.notification.support.MutableClock;
import com.rcjabin.notification.support.ScriptedGateway;
import com.rcjabin.notification.support.TestData;
import com.rcjabin.notification.support.TestDatabase;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

class DeliveryEngineVerificationTest extends EvidenceTest {

    @Test
    @CaseEvidence(id = "INVENTORY-200-APPLIED", requirements = {"R-INVENTORY", "R-SUCCESS"}, scenario = "inventory",
            given = "库存供应商明确返回 APPLIED", expected = "任务成功且不发起状态查询或补偿")
    void inventoryAppliedSucceeds() {
        try (Fixture f = new Fixture()) {
            f.gateway.mutation(TestData.json(200, "{\"result\":\"APPLIED\"}"));
            String id = f.accept(Scene.PURCHASE_INVENTORY, "inventory-demo", "inventory:applied");
            f.runDue();
            NotificationTask task = f.task(id);
            EvidenceContext.actual("status", task.getStatus().name());
            EvidenceContext.actual("mutationCalls", f.gateway.getMutationCalls());
            EvidenceContext.actual("queryCalls", f.gateway.getQueryCalls());
            assertEquals(TaskStatus.SUCCEEDED, task.getStatus());
            assertEquals(1, f.gateway.getMutationCalls());
            assertEquals(0, f.gateway.getQueryCalls());
        }
    }

    @Test
    @CaseEvidence(id = "RETRY-TRANSIENT-THEN-SUCCESS", requirements = {"R-RETRY"}, scenario = "retry",
            given = "广告供应商先返回 503，随后成功", expected = "按确定退避时间执行第二次调用并成功")
    void transientFailureRetriesThenSucceeds() {
        try (Fixture f = new Fixture()) {
            f.gateway.mutation(TestData.json(503, "{}"))
                    .mutation(TestData.json(200, "{\"code\":0}"));
            String id = f.accept(Scene.USER_REGISTERED_FROM_AD, "ad-demo", "ad:retry");
            f.runDue();
            NotificationTask waiting = f.task(id);
            assertEquals(TaskStatus.RETRY_WAIT, waiting.getStatus());
            Duration delay = Duration.between(f.clock.instant(), waiting.getNextActionAt());
            EvidenceContext.actual("retryDelayMillis", delay.toMillis());
            assertEquals(1177L, delay.toMillis());
            f.clock.advance(delay);
            f.runDue();
            NotificationTask done = f.task(id);
            EvidenceContext.actual("status", done.getStatus().name());
            EvidenceContext.actual("attemptCount", done.getAttemptCount());
            assertEquals(TaskStatus.SUCCEEDED, done.getStatus());
            assertEquals(2, done.getAttemptCount());
        }
    }

    @Test
    @CaseEvidence(id = "RETRY-PERMANENT-ZERO", requirements = {"R-PERMANENT-FAILURE", "R-COMPENSATION"}, scenario = "inventory",
            given = "库存明确返回 INSUFFICIENT_STOCK", expected = "不重试修改接口并更新订单为 INVENTORY_FAILED")
    void permanentInventoryFailureCompensatesWithoutRetry() {
        try (Fixture f = new Fixture()) {
            f.gateway.mutation(TestData.json(200, "{\"result\":\"INSUFFICIENT_STOCK\"}"));
            String id = f.accept(Scene.PURCHASE_INVENTORY, "inventory-demo", "inventory:no-stock");
            f.runDue();
            f.runDue();
            NotificationTask task = f.task(id);
            String orderStatus = f.db.orders.findStatus("ORDER-1").get();
            EvidenceContext.actual("taskStatus", task.getStatus().name());
            EvidenceContext.actual("orderStatus", orderStatus);
            EvidenceContext.actual("mutationCalls", f.gateway.getMutationCalls());
            assertEquals(TaskStatus.COMPENSATED, task.getStatus());
            assertEquals("INVENTORY_FAILED", orderStatus);
            assertEquals(1, f.gateway.getMutationCalls());
        }
    }

    @Test
    @CaseEvidence(id = "UNKNOWN-APPLIED", requirements = {"R-RESULT-QUERY", "R-IDEMPOTENCY"}, scenario = "unknown-result",
            given = "库存读取超时，状态查询返回 APPLIED", expected = "任务成功且修改接口调用总数为 1")
    void timeoutThenAppliedQueryAvoidsDuplicateMutation() {
        try (Fixture f = new Fixture()) {
            f.gateway.mutation(new TransportException("read timeout", true, new RuntimeException()))
                    .query(TestData.json(200, "{\"status\":\"APPLIED\"}"));
            String id = f.accept(Scene.PURCHASE_INVENTORY, "inventory-demo", "inventory:timeout-applied");
            f.runDue();
            f.clock.advance(Duration.ofSeconds(2));
            f.runDue();
            NotificationTask task = f.task(id);
            EvidenceContext.actual("status", task.getStatus().name());
            EvidenceContext.actual("mutationCalls", f.gateway.getMutationCalls());
            EvidenceContext.actual("queryCalls", f.gateway.getQueryCalls());
            assertEquals(TaskStatus.SUCCEEDED, task.getStatus());
            assertEquals(1, f.gateway.getMutationCalls());
            assertEquals(1, f.gateway.getQueryCalls());
        }
    }

    @Test
    @CaseEvidence(id = "UNKNOWN-NOT-FOUND", requirements = {"R-RESULT-QUERY", "R-IDEMPOTENCY"}, scenario = "unknown-result",
            given = "库存读取超时，查询确认 NOT_FOUND，随后重试成功", expected = "确认未执行后沿用原请求号重试")
    void notFoundQueryAllowsRetryWithSameRequestId() {
        try (Fixture f = new Fixture()) {
            f.gateway.mutation(new TransportException("read timeout", true, new RuntimeException()))
                    .query(TestData.json(200, "{\"status\":\"NOT_FOUND\"}"))
                    .mutation(TestData.json(200, "{\"result\":\"APPLIED\"}"));
            String id = f.accept(Scene.PURCHASE_INVENTORY, "inventory-demo", "inventory:not-found");
            f.runDue();
            f.clock.advance(Duration.ofSeconds(2));
            f.runDue();
            NotificationTask waiting = f.task(id);
            Duration retryDelay = Duration.between(f.clock.instant(), waiting.getNextActionAt());
            EvidenceContext.actual("retryDelayMillis", retryDelay.toMillis());
            assertEquals(1064L, retryDelay.toMillis());
            f.clock.advance(retryDelay);
            f.runDue();
            NotificationTask task = f.task(id);
            String first = f.gateway.getMutationRequests().get(0).getBody();
            String second = f.gateway.getMutationRequests().get(1).getBody();
            EvidenceContext.actual("status", task.getStatus().name());
            EvidenceContext.actual("sameRequestBody", first.equals(second));
            assertEquals(TaskStatus.SUCCEEDED, task.getStatus());
            assertEquals(first, second);
        }
    }

    @Test
    @CaseEvidence(id = "UNKNOWN-PROCESSING", requirements = {"R-RESULT-QUERY"}, scenario = "unknown-result",
            given = "库存返回 202，第一次查询 PROCESSING，第二次查询 APPLIED", expected = "只重复查询且不重复修改")
    void processingStateSchedulesAnotherQuery() {
        try (Fixture f = new Fixture()) {
            f.gateway.mutation(TestData.json(202, "{}", "X-Accepted", "true"))
                    .query(TestData.json(200, "{\"status\":\"PROCESSING\"}"))
                    .query(TestData.json(200, "{\"status\":\"APPLIED\"}"));
            String id = f.accept(Scene.PURCHASE_INVENTORY, "inventory-demo", "inventory:processing");
            f.runDue();
            f.clock.advance(Duration.ofSeconds(2));
            f.runDue();
            f.clock.advance(Duration.ofSeconds(2));
            f.runDue();
            NotificationTask task = f.task(id);
            EvidenceContext.actual("status", task.getStatus().name());
            EvidenceContext.actual("mutationCalls", f.gateway.getMutationCalls());
            EvidenceContext.actual("queryCalls", f.gateway.getQueryCalls());
            assertEquals(TaskStatus.SUCCEEDED, task.getStatus());
            assertEquals(1, f.gateway.getMutationCalls());
            assertEquals(2, f.gateway.getQueryCalls());
        }
    }

    @Test
    @CaseEvidence(id = "UNKNOWN-QUERY-UNAVAILABLE", requirements = {"R-RESULT-QUERY", "R-ALERT"}, scenario = "unknown-result",
            given = "修改结果未知且查询接口连续三次不可用", expected = "进入 SUSPENDED 且修改接口不重复调用")
    void unavailableQuerySuspendsTask() {
        try (Fixture f = new Fixture()) {
            f.gateway.mutation(new TransportException("read timeout", true, new RuntimeException()));
            for (int i = 0; i < 3; i++) {
                f.gateway.query(new TransportException("query unavailable", false, new RuntimeException()));
            }
            String id = f.accept(Scene.PURCHASE_INVENTORY, "inventory-demo", "inventory:query-down");
            f.runDue();
            for (int i = 0; i < 3; i++) {
                f.clock.advance(Duration.ofSeconds(2));
                f.runDue();
            }
            NotificationTask task = f.task(id);
            EvidenceContext.actual("status", task.getStatus().name());
            EvidenceContext.actual("mutationCalls", f.gateway.getMutationCalls());
            EvidenceContext.actual("queryCalls", f.gateway.getQueryCalls());
            assertEquals(TaskStatus.SUSPENDED, task.getStatus());
            assertEquals(1, f.gateway.getMutationCalls());
            assertEquals(3, f.gateway.getQueryCalls());
        }
    }

    @Test
    @CaseEvidence(id = "CRM-AUTH-FAILURE", requirements = {"R-ALERT", "R-NO-USELESS-RETRY"}, scenario = "crm",
            given = "CRM 返回 401", expected = "任务暂停、供应商操作暂停且无重试")
    void crmAuthenticationFailurePausesOperation() {
        try (Fixture f = new Fixture()) {
            f.gateway.mutation(TestData.json(401, "{}"));
            String id = f.accept(Scene.SUBSCRIPTION_PAID, "crm-demo", "crm:auth");
            f.runDue();
            NotificationTask task = f.task(id);
            EvidenceContext.actual("status", task.getStatus().name());
            EvidenceContext.actual("paused", f.monitor.isPaused("crm-demo", "updateContactStatus"));
            assertEquals(TaskStatus.SUSPENDED, task.getStatus());
            assertTrue(f.monitor.isPaused("crm-demo", "updateContactStatus"));
            assertEquals(1, f.gateway.getMutationCalls());
        }
    }

    @Test
    @CaseEvidence(id = "COMPENSATE-IDEMPOTENT", requirements = {"R-COMPENSATION", "R-IDEMPOTENCY"}, scenario = "inventory",
            given = "同一库存任务重复调用订单补偿", expected = "两次返回成功且订单只发生一次状态迁移")
    void compensationIsIdempotent() {
        try (Fixture f = new Fixture()) {
            String id = f.accept(Scene.PURCHASE_INVENTORY, "inventory-demo", "inventory:comp-idem");
            NotificationTask task = f.task(id);
            task.setLastError("库存不足");
            boolean first = f.compensation.compensate(task);
            boolean second = f.compensation.compensate(task);
            Long version = f.db.jdbc.queryForObject("SELECT version FROM demo_order WHERE order_id = 'ORDER-1'", Long.class);
            EvidenceContext.actual("first", first);
            EvidenceContext.actual("second", second);
            EvidenceContext.actual("orderVersion", version);
            assertTrue(first);
            assertTrue(second);
            assertEquals(1L, version.longValue());
        }
    }

    @Test
    @CaseEvidence(id = "HTTP-429-RETRY-AFTER", requirements = {"R-RETRY", "R-RATE-LIMIT"}, scenario = "retry",
            given = "广告供应商返回 429 和 Retry-After=120", expected = "等待时间受本地 60 秒上限约束")
    void retryAfterIsCapped() {
        try (Fixture f = new Fixture()) {
            f.gateway.mutation(TestData.json(429, "{}", "Retry-After", "120"));
            String id = f.accept(Scene.USER_REGISTERED_FROM_AD, "ad-demo", "ad:429");
            f.runDue();
            NotificationTask task = f.task(id);
            long delay = Duration.between(f.clock.instant(), task.getNextActionAt()).getSeconds();
            EvidenceContext.actual("status", task.getStatus().name());
            EvidenceContext.actual("delaySeconds", delay);
            assertEquals(TaskStatus.RETRY_WAIT, task.getStatus());
            assertEquals(60L, delay);
        }
    }

    @Test
    @CaseEvidence(id = "UNKNOWN-REJECTED", requirements = {"R-RESULT-QUERY", "R-COMPENSATION"}, scenario = "unknown-result",
            given = "库存调用结果未知，查询返回 REJECTED", expected = "禁止修改重试并更新订单为库存失败")
    void rejectedQueryTriggersCompensation() {
        try (Fixture f = new Fixture()) {
            f.gateway.mutation(new TransportException("read timeout", true, new RuntimeException()))
                    .query(TestData.json(200, "{\"status\":\"REJECTED\"}"));
            String id = f.accept(Scene.PURCHASE_INVENTORY, "inventory-demo", "inventory:rejected");
            f.runDue();
            f.clock.advance(Duration.ofSeconds(2));
            f.runDue();
            f.runDue();
            NotificationTask task = f.task(id);
            EvidenceContext.actual("status", task.getStatus().name());
            EvidenceContext.actual("orderStatus", f.db.orders.findStatus("ORDER-1").get());
            EvidenceContext.actual("mutationCalls", f.gateway.getMutationCalls());
            assertEquals(TaskStatus.COMPENSATED, task.getStatus());
            assertEquals("INVENTORY_FAILED", f.db.orders.findStatus("ORDER-1").get());
            assertEquals(1, f.gateway.getMutationCalls());
        }
    }

    @Test
    @CaseEvidence(id = "RETRY-EXHAUSTED-AD", requirements = {"R-RETRY", "R-BULK-REPLAY"}, scenario = "ad",
            given = "广告供应商连续五次返回 503", expected = "进入 RETRY_EXHAUSTED 并保留任务")
    void adRetriesAreBounded() {
        try (Fixture f = new Fixture()) {
            for (int i = 0; i < 5; i++) f.gateway.mutation(TestData.json(503, "{}"));
            String id = f.accept(Scene.USER_REGISTERED_FROM_AD, "ad-demo", "ad:exhausted");
            f.runDue();
            long[] expectedDelays = {1113L, 2075L, 4397L, 9492L};
            for (long expectedDelay : expectedDelays) {
                NotificationTask waiting = f.task(id);
                Duration delay = Duration.between(f.clock.instant(), waiting.getNextActionAt());
                assertEquals(expectedDelay, delay.toMillis());
                f.clock.advance(delay);
                f.runDue();
            }
            NotificationTask task = f.task(id);
            EvidenceContext.actual("status", task.getStatus().name());
            EvidenceContext.actual("attemptCount", task.getAttemptCount());
            assertEquals(TaskStatus.RETRY_EXHAUSTED, task.getStatus());
            assertEquals(5, task.getAttemptCount());
        }
    }

    @Test
    @CaseEvidence(id = "COMPENSATE-INVENTORY", requirements = {"R-COMPENSATION"}, scenario = "inventory",
            given = "库存明确返回 SKU_NOT_FOUND", expected = "订单状态通过幂等补偿端口更新为 INVENTORY_FAILED")
    void inventorySkuMissingUpdatesOrderState() {
        try (Fixture f = new Fixture()) {
            f.gateway.mutation(TestData.json(200, "{\"result\":\"SKU_NOT_FOUND\"}"));
            String id = f.accept(Scene.PURCHASE_INVENTORY, "inventory-demo", "inventory:sku-missing");
            f.runDue();
            f.runDue();
            EvidenceContext.actual("taskStatus", f.task(id).getStatus().name());
            EvidenceContext.actual("orderStatus", f.db.orders.findStatus("ORDER-1").get());
            assertEquals(TaskStatus.COMPENSATED, f.task(id).getStatus());
            assertEquals("INVENTORY_FAILED", f.db.orders.findStatus("ORDER-1").get());
        }
    }

    @Test
    @CaseEvidence(id = "COMPENSATE-FAILURE", requirements = {"R-COMPENSATION", "R-ALERT"}, scenario = "inventory",
            given = "订单补偿端口连续三次失败", expected = "有限重试后进入 COMPENSATION_FAILED")
    void compensationFailureIsBounded() {
        try (Fixture f = new Fixture()) {
            InventoryCompensationHandler failing = new InventoryCompensationHandler(f.db.orders, f.mapper, f.audit, f.clock) {
                @Override public boolean compensate(NotificationTask task) { return false; }
            };
            DeliveryEngine engine = f.engineWithCompensation(failing);
            f.gateway.mutation(TestData.json(200, "{\"result\":\"INSUFFICIENT_STOCK\"}"));
            String id = f.accept(Scene.PURCHASE_INVENTORY, "inventory-demo", "inventory:comp-fail");
            f.runDue(engine);
            f.runDue(engine);
            f.clock.advance(Duration.ofSeconds(2));
            f.runDue(engine);
            f.clock.advance(Duration.ofSeconds(2));
            f.runDue(engine);
            NotificationTask task = f.task(id);
            EvidenceContext.actual("status", task.getStatus().name());
            EvidenceContext.actual("compensationAttempts", task.getCompensationAttemptCount());
            assertEquals(TaskStatus.COMPENSATION_FAILED, task.getStatus());
            assertEquals(3, task.getCompensationAttemptCount());
        }
    }

    @Test
    @CaseEvidence(id = "RECOVERY-AFTER-DOWNSTREAM-SUCCESS", requirements = {"R-RECOVERY", "R-RESULT-QUERY"}, scenario = "recovery",
            given = "供应商已处理，进程在本地成功落库前失去结果", expected = "恢复后查询 APPLIED，修改接口总调用数保持 1")
    void crashWindowConvergesByStatusQuery() {
        try (Fixture f = new Fixture()) {
            f.gateway.mutation(new TransportException("connection lost", true, new RuntimeException()))
                    .query(TestData.json(200, "{\"status\":\"APPLIED\"}"));
            String id = f.accept(Scene.PURCHASE_INVENTORY, "inventory-demo", "inventory:crash-window");
            f.runDue();
            f.clock.advance(Duration.ofSeconds(2));
            f.runDue();
            EvidenceContext.actual("status", f.task(id).getStatus().name());
            EvidenceContext.actual("mutationCalls", f.gateway.getMutationCalls());
            assertEquals(TaskStatus.SUCCEEDED, f.task(id).getStatus());
            assertEquals(1, f.gateway.getMutationCalls());
        }
    }

    private static final class Fixture implements AutoCloseable {
        final TestDatabase db = new TestDatabase();
        final ObjectMapper mapper = new ObjectMapper();
        final MutableClock clock = new MutableClock(Instant.parse("2026-07-14T02:00:00Z"));
        final InMemoryAuditLogger audit = new InMemoryAuditLogger();
        final ScriptedGateway gateway = new ScriptedGateway();
        final VendorAdapterRegistry registry = new VendorAdapterRegistry(Arrays.asList(
                new AdNotificationAdapter(mapper, "http://ad"),
                new CrmNotificationAdapter(mapper, "http://crm"),
                new InventoryNotificationAdapter(mapper, "http://inventory")));
        final SupplierFailureMonitor monitor = new SupplierFailureMonitor(audit, clock);
        final InventoryCompensationHandler compensation = new InventoryCompensationHandler(db.orders, mapper, audit, clock);
        final DeliveryEngine engine = new DeliveryEngine(db.notifications, registry, gateway, compensation,
                monitor, audit, clock, 30000L);
        final NotificationService service = new NotificationService(db.notifications, db.orders, registry,
                () -> {}, mapper, clock);

        String accept(Scene scene, String vendor, String key) {
            NotificationCommand command = TestData.command(scene, vendor, key);
            AcceptResult result = service.accept(command);
            return result.getNotificationId();
        }

        void runDue() {
            runDue(engine);
        }

        void runDue(DeliveryEngine selectedEngine) {
            for (NotificationTask task : db.notifications.findDue(clock.instant(), 100)) {
                selectedEngine.processCandidate(task);
            }
        }

        DeliveryEngine engineWithCompensation(InventoryCompensationHandler selectedCompensation) {
            return new DeliveryEngine(db.notifications, registry, gateway, selectedCompensation,
                    monitor, audit, clock, 30000L);
        }

        NotificationTask task(String id) { return db.notifications.findById(id).get(); }
        @Override public void close() { db.close(); }
    }
}
