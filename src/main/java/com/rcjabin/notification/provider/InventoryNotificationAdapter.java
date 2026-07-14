package com.rcjabin.notification.provider;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rcjabin.notification.domain.NotificationTask;
import com.rcjabin.notification.domain.Scene;
import com.rcjabin.notification.gateway.OutboundRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

@Component
public class InventoryNotificationAdapter implements VendorNotificationAdapter {
    public static final String VENDOR = "inventory-demo";
    private final ObjectMapper mapper;
    private final String baseUrl;
    private final SuccessEvaluator successEvaluator;
    private final FailureClassifier failureClassifier;
    private final OperationStatusEvaluator statusEvaluator;
    private final DeliveryPolicy policy = new DeliveryPolicy(4, 3,
            new Duration[]{Duration.ofSeconds(1), Duration.ofSeconds(2), Duration.ofSeconds(4), Duration.ofSeconds(8)},
            Duration.ofSeconds(2));

    public InventoryNotificationAdapter(ObjectMapper mapper,
                                        @Value("${notification.providers.inventory-base-url:http://127.0.0.1:19083}") String baseUrl) {
        this.mapper = mapper;
        this.baseUrl = baseUrl;
        this.successEvaluator = new InventorySuccessEvaluator(mapper);
        this.failureClassifier = new InventoryFailureClassifier(mapper);
        this.statusEvaluator = new JsonOperationStatusEvaluator(mapper);
    }

    @Override
    public ProviderKey supports() { return new ProviderKey(Scene.PURCHASE_INVENTORY, VENDOR); }

    @Override
    public String operation() { return "decreaseStock"; }

    @Override
    public OutboundRequest buildRequest(NotificationTask task) {
        Map<String, Object> payload = JsonSupport.object(mapper, task.getPayload());
        int quantity = Integer.parseInt(String.valueOf(payload.get("quantity")));
        String body = "request_no=" + encode(task.getDownstreamRequestId()) +
                "&sku=" + encode(String.valueOf(payload.get("sku"))) +
                "&delta=" + encode(String.valueOf(-quantity));
        Map<String, String> headers = new LinkedHashMap<String, String>();
        headers.put("X-Signature", sha256(body + ":demo-inventory-secret"));
        headers.put("Content-Type", "application/x-www-form-urlencoded");
        return new OutboundRequest("POST", baseUrl + "/stock/change", headers, body);
    }

    @Override
    public OutboundRequest buildStatusQuery(NotificationTask task) {
        Map<String, String> headers = new LinkedHashMap<String, String>();
        headers.put("X-Signature", sha256(task.getDownstreamRequestId() + ":demo-inventory-secret"));
        return new OutboundRequest("GET", baseUrl + "/stock/change/status?request_no=" +
                encode(task.getDownstreamRequestId()), headers, null);
    }

    @Override public SuccessEvaluator successEvaluator() { return successEvaluator; }
    @Override public FailureClassifier failureClassifier() { return failureClassifier; }
    @Override public OperationStatusEvaluator operationStatusEvaluator() { return statusEvaluator; }
    @Override public DeliveryPolicy deliveryPolicy() { return policy; }

    private static String encode(String value) {
        try { return URLEncoder.encode(value, "UTF-8"); }
        catch (Exception error) { throw new IllegalArgumentException(error); }
    }

    private static String sha256(String value) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder output = new StringBuilder();
            for (byte current : hash) output.append(String.format("%02x", current));
            return output.toString();
        } catch (Exception error) {
            throw new IllegalStateException(error);
        }
    }
}
