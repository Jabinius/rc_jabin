package com.rcjabin.notification.gateway;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rcjabin.notification.domain.NotificationTask;
import com.rcjabin.notification.domain.Scene;
import com.rcjabin.notification.audit.JsonLineAuditLogger;
import com.rcjabin.notification.provider.AdNotificationAdapter;
import com.rcjabin.notification.provider.CrmNotificationAdapter;
import com.rcjabin.notification.provider.InventoryNotificationAdapter;
import com.rcjabin.notification.provider.VendorNotificationAdapter;
import com.rcjabin.notification.support.CaseEvidence;
import com.rcjabin.notification.support.EvidenceContext;
import com.rcjabin.notification.support.EvidenceTest;
import com.rcjabin.notification.support.InMemoryAuditLogger;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class UnifiedGatewayVerificationTest extends EvidenceTest {

    @Test
    @CaseEvidence(id = "AD-HTTP-DEMO", requirements = {"R-DEMO-AD", "R-UNIFIED-GATEWAY"}, scenario = "ad",
            given = "广告适配器通过统一网关调用本地 HTTP 供应商", expected = "真实 POST 请求格式正确并解析成功响应")
    void adDemoUsesRealLocalHttpCall() throws Exception {
        try (LocalServer server = new LocalServer("/v1/conversions/register", "{\"code\":0}")) {
            VendorNotificationAdapter adapter = new AdNotificationAdapter(new ObjectMapper(), server.baseUrl());
            RawHttpResponse response = gateway().execute(task(Scene.USER_REGISTERED_FROM_AD, "ad-demo",
                            "{\"clickId\":\"C1\",\"userId\":\"U1\",\"registeredAt\":1}"),
                    adapter.operation(), false, adapter.buildRequest(task(Scene.USER_REGISTERED_FROM_AD, "ad-demo",
                            "{\"clickId\":\"C1\",\"userId\":\"U1\",\"registeredAt\":1}")));
            EvidenceContext.actual("method", server.method);
            EvidenceContext.actual("path", server.path);
            EvidenceContext.actual("body", server.body);
            assertEquals("POST", server.method);
            assertTrue(server.body.contains("click_id"));
            assertTrue(adapter.successEvaluator().isSuccess(response));
        }
    }

    @Test
    @CaseEvidence(id = "CRM-HTTP-DEMO", requirements = {"R-DEMO-CRM", "R-UNIFIED-GATEWAY"}, scenario = "crm",
            given = "CRM 适配器通过统一网关调用本地 HTTP 供应商", expected = "真实 PATCH 请求和 Bearer 鉴权正确")
    void crmDemoUsesRealPatchCall() throws Exception {
        try (LocalServer server = new LocalServer("/api/contacts/U1/status", "{\"success\":true}")) {
            VendorNotificationAdapter adapter = new CrmNotificationAdapter(new ObjectMapper(), server.baseUrl());
            NotificationTask task = task(Scene.SUBSCRIPTION_PAID, "crm-demo",
                    "{\"userId\":\"U1\",\"subscriptionNo\":\"S1\"}");
            RawHttpResponse response = gateway().execute(task, adapter.operation(), false, adapter.buildRequest(task));
            EvidenceContext.actual("method", server.method);
            EvidenceContext.actual("authorizationPresent", server.authorization != null);
            assertEquals("PATCH", server.method);
            assertTrue(server.authorization.startsWith("Bearer "));
            assertTrue(adapter.successEvaluator().isSuccess(response));
        }
    }

    @Test
    @CaseEvidence(id = "INVENTORY-HTTP-DEMO", requirements = {"R-DEMO-INVENTORY", "R-UNIFIED-GATEWAY"}, scenario = "inventory",
            given = "库存适配器通过统一网关调用本地 HTTP 供应商", expected = "真实表单请求包含稳定请求号和负库存变化")
    void inventoryDemoUsesRealFormCall() throws Exception {
        try (LocalServer server = new LocalServer("/stock/change", "{\"result\":\"APPLIED\"}")) {
            VendorNotificationAdapter adapter = new InventoryNotificationAdapter(new ObjectMapper(), server.baseUrl());
            NotificationTask task = task(Scene.PURCHASE_INVENTORY, "inventory-demo",
                    "{\"orderId\":\"O1\",\"sku\":\"SKU-1\",\"quantity\":2}");
            RawHttpResponse response = gateway().execute(task, adapter.operation(), false, adapter.buildRequest(task));
            EvidenceContext.actual("method", server.method);
            EvidenceContext.actual("body", server.body);
            assertEquals("POST", server.method);
            assertTrue(server.body.contains("request_no=request-1"));
            assertTrue(server.body.contains("delta=-2"));
            assertTrue(adapter.successEvaluator().isSuccess(response));
        }
    }

    @Test
    @CaseEvidence(id = "AUDIT-REDACTION", requirements = {"R-AUDIT", "R-SECURITY"}, scenario = "audit",
            given = "请求包含 Authorization、邮箱和超长响应", expected = "统一网关产生审计且敏感字段被屏蔽")
    void gatewayAuditMasksSecretsAndPersonalData() {
        InMemoryAuditLogger audit = new InMemoryAuditLogger();
        HttpTransport transport = request -> new RawHttpResponse(200,
                java.util.Collections.<String, java.util.List<String>>emptyMap(), "{\"success\":true}");
        DefaultOutboundHttpGateway gateway = new DefaultOutboundHttpGateway(transport, audit, new ObjectMapper());
        Map<String, String> headers = new LinkedHashMap<String, String>();
        headers.put("Authorization", "Bearer secret");
        headers.put("Content-Type", "application/json");
        OutboundRequest request = new OutboundRequest("POST", "http://local/audit", headers,
                "{\"email\":\"user@example.com\",\"userId\":\"U1\"}");
        gateway.execute(task(Scene.SUBSCRIPTION_PAID, "crm-demo", "{}"), "audit", false, request);
        Map<String, Object> event = audit.events().get(0);
        Map<?, ?> sanitizedHeaders = (Map<?, ?>) event.get("requestHeaders");
        String sanitizedBody = String.valueOf(event.get("requestBody"));
        EvidenceContext.actual("authorization", sanitizedHeaders.get("Authorization"));
        EvidenceContext.actual("body", sanitizedBody);
        assertEquals("***", sanitizedHeaders.get("Authorization"));
        assertFalse(sanitizedBody.contains("user@example.com"));
        assertTrue(sanitizedBody.contains("***"));
    }

    private DefaultOutboundHttpGateway gateway() {
        ObjectMapper mapper = new ObjectMapper();
        return new DefaultOutboundHttpGateway(new ApacheHttpTransport(),
                new JsonLineAuditLogger(mapper, "REPORT/evidence/audit-events.jsonl"), mapper);
    }

    private NotificationTask task(Scene scene, String vendor, String payload) {
        NotificationTask task = new NotificationTask();
        task.setId("task-1");
        task.setScene(scene);
        task.setVendor(vendor);
        task.setPayload(payload);
        task.setDownstreamRequestId("request-1");
        task.setAttemptCount(1);
        task.setCreatedAt(Instant.EPOCH);
        task.setUpdatedAt(Instant.EPOCH);
        return task;
    }

    private static final class LocalServer implements AutoCloseable {
        private final HttpServer server;
        volatile String method;
        volatile String path;
        volatile String body;
        volatile String authorization;

        LocalServer(String context, String responseBody) throws IOException {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext(context, exchange -> {
                method = exchange.getRequestMethod();
                path = exchange.getRequestURI().getPath();
                authorization = exchange.getRequestHeaders().getFirst("Authorization");
                body = read(exchange.getRequestBody());
                byte[] response = responseBody.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, response.length);
                exchange.getResponseBody().write(response);
                exchange.close();
            });
            server.start();
        }

        String baseUrl() { return "http://127.0.0.1:" + server.getAddress().getPort(); }

        @Override public void close() { server.stop(0); }

        private static String read(InputStream input) throws IOException {
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            byte[] buffer = new byte[1024];
            int count;
            while ((count = input.read(buffer)) >= 0) output.write(buffer, 0, count);
            return new String(output.toByteArray(), StandardCharsets.UTF_8);
        }
    }
}
