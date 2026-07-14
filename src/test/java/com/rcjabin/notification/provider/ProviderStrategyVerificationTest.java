package com.rcjabin.notification.provider;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rcjabin.notification.domain.DeliveryEvaluation;
import com.rcjabin.notification.domain.EvaluationType;
import com.rcjabin.notification.domain.NotificationTask;
import com.rcjabin.notification.domain.Scene;
import com.rcjabin.notification.gateway.OutboundRequest;
import com.rcjabin.notification.gateway.RawHttpResponse;
import com.rcjabin.notification.support.CaseEvidence;
import com.rcjabin.notification.support.EvidenceContext;
import com.rcjabin.notification.support.EvidenceTest;
import com.rcjabin.notification.support.TestData;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Arrays;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.*;

class ProviderStrategyVerificationTest extends EvidenceTest {
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    @CaseEvidence(id = "AD-200-CODE-0", requirements = {"R-ADAPTER", "R-SUCCESS"}, scenario = "ad",
            given = "广告供应商返回 HTTP 200 和业务码 0", expected = "成功且请求映射包含 API Key 与幂等键")
    void adSuccessAndMapping() {
        AdNotificationAdapter adapter = new AdNotificationAdapter(mapper, "http://localhost:1");
        NotificationTask task = task(Scene.USER_REGISTERED_FROM_AD, "ad-demo",
                "{\"clickId\":\"C1\",\"userId\":\"U1\",\"registeredAt\":1}");
        OutboundRequest request = adapter.buildRequest(task);
        boolean success = adapter.successEvaluator().isSuccess(TestData.json(200, "{\"code\":0}"));
        EvidenceContext.actual("method", request.getMethod());
        EvidenceContext.actual("hasApiKey", request.getHeaders().containsKey("X-Api-Key"));
        EvidenceContext.actual("idempotencyKey", request.getHeaders().get("Idempotency-Key"));
        EvidenceContext.actual("success", success);
        assertTrue(success);
        assertEquals("POST", request.getMethod());
        assertEquals("request-1", request.getHeaders().get("Idempotency-Key"));
    }

    @Test
    @CaseEvidence(id = "AD-200-TEMP-BUSY", requirements = {"R-BUSINESS-CODE", "R-RETRY"}, scenario = "ad",
            given = "广告供应商返回 HTTP 200 和业务码 1008", expected = "分类为可重试业务失败")
    void adBusinessCodeCanFailWithinHttp200() {
        AdFailureClassifier classifier = new AdFailureClassifier(mapper);
        DeliveryEvaluation result = classifier.classify(TestData.json(200, "{\"code\":1008}"));
        EvidenceContext.actual("evaluation", result.getType().name());
        EvidenceContext.actual("vendorCode", result.getVendorCode());
        assertEquals(EvaluationType.RETRYABLE, result.getType());
        assertEquals("1008", result.getVendorCode());
    }

    @Test
    @CaseEvidence(id = "AD-200-INVALID-CLICK", requirements = {"R-PERMANENT-FAILURE"}, scenario = "ad",
            given = "广告供应商返回 click id 无效", expected = "分类为永久业务失败")
    void adInvalidClickIsPermanent() {
        DeliveryEvaluation result = new AdFailureClassifier(mapper)
                .classify(TestData.json(200, "{\"code\":4001}"));
        EvidenceContext.actual("evaluation", result.getType().name());
        assertEquals(EvaluationType.PERMANENT, result.getType());
    }

    @Test
    @CaseEvidence(id = "CRM-409-ALREADY-STATUS", requirements = {"R-IDEMPOTENCY", "R-CRM"}, scenario = "crm",
            given = "CRM 返回 409 和 ALREADY_IN_STATUS", expected = "映射为幂等成功")
    void crmAlreadyInStatusIsSuccess() {
        RawHttpResponse response = TestData.json(409, "{\"error\":{\"code\":\"ALREADY_IN_STATUS\"}}");
        boolean success = new CrmSuccessEvaluator(mapper).isSuccess(response);
        EvidenceContext.actual("success", success);
        assertTrue(success);
    }

    @Test
    @CaseEvidence(id = "INVENTORY-202-ACCEPTED", requirements = {"R-202-SEMANTICS", "R-RESULT-QUERY"}, scenario = "inventory",
            given = "库存返回 HTTP 202 和 X-Accepted=true", expected = "结果未知并进入状态查询，不能直接成功")
    void inventoryAcceptedRequiresQuery() {
        RawHttpResponse response = TestData.json(202, "{}", "X-Accepted", "true");
        InventorySuccessEvaluator success = new InventorySuccessEvaluator(mapper);
        DeliveryEvaluation failure = new InventoryFailureClassifier(mapper).classify(response);
        EvidenceContext.actual("success", success.isSuccess(response));
        EvidenceContext.actual("evaluation", failure.getType().name());
        assertFalse(success.isSuccess(response));
        assertEquals(EvaluationType.UNKNOWN, failure.getType());
    }

    @Test
    @CaseEvidence(id = "PROTOCOL-MALFORMED-BODY", requirements = {"R-PROTOCOL-ERROR"}, scenario = "provider-common",
            given = "供应商返回无法解析的 JSON", expected = "分类为协议异常并允许有限重试")
    void malformedBodyIsProtocolError() {
        DeliveryEvaluation result = new AdFailureClassifier(mapper).classify(TestData.json(200, "not-json"));
        EvidenceContext.actual("evaluation", result.getType().name());
        EvidenceContext.actual("category", result.getCategory().name());
        assertEquals(EvaluationType.RETRYABLE, result.getType());
        assertEquals("PROTOCOL_ERROR", result.getCategory().name());
    }

    @Test
    @CaseEvidence(id = "VENDOR-NO-QUERY-CONTRACT", requirements = {"R-RESULT-QUERY"}, scenario = "provider-contract",
            given = "关键供应商适配器缺少结果查询策略", expected = "注册表拒绝加载")
    void registryRejectsAdapterWithoutQueryContract() {
        VendorNotificationAdapter invalid = new VendorNotificationAdapter() {
            @Override public ProviderKey supports() { return new ProviderKey(Scene.PURCHASE_INVENTORY, "invalid"); }
            @Override public String operation() { return "change"; }
            @Override public OutboundRequest buildRequest(NotificationTask task) { return null; }
            @Override public OutboundRequest buildStatusQuery(NotificationTask task) { return null; }
            @Override public SuccessEvaluator successEvaluator() { return new SuccessEvaluator() {
                @Override public boolean isSuccess(RawHttpResponse response) { return false; }
                @Override public String successCode(RawHttpResponse response) { return null; }
            }; }
            @Override public FailureClassifier failureClassifier() { return response -> null; }
            @Override public OperationStatusEvaluator operationStatusEvaluator() { return null; }
            @Override public DeliveryPolicy deliveryPolicy() { return new DeliveryPolicy(1, 1,
                    new java.time.Duration[]{java.time.Duration.ZERO}, java.time.Duration.ZERO); }
        };
        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> new VendorAdapterRegistry(Collections.singletonList(invalid)));
        EvidenceContext.actual("errorType", error.getClass().getSimpleName());
    }

    private NotificationTask task(Scene scene, String vendor, String payload) {
        NotificationTask task = new NotificationTask();
        task.setId("task-1");
        task.setScene(scene);
        task.setVendor(vendor);
        task.setPayload(payload);
        task.setDownstreamRequestId("request-1");
        task.setCreatedAt(Instant.EPOCH);
        task.setUpdatedAt(Instant.EPOCH);
        return task;
    }
}
