package com.rcjabin.notification.provider;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rcjabin.notification.domain.NotificationTask;
import com.rcjabin.notification.domain.Scene;
import com.rcjabin.notification.gateway.OutboundRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.URLEncoder;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

@Component
public class CrmNotificationAdapter implements VendorNotificationAdapter {
    public static final String VENDOR = "crm-demo";
    private final ObjectMapper mapper;
    private final String baseUrl;
    private final SuccessEvaluator successEvaluator;
    private final FailureClassifier failureClassifier;
    private final OperationStatusEvaluator statusEvaluator;
    private final DeliveryPolicy policy = new DeliveryPolicy(4, 3,
            new Duration[]{Duration.ofSeconds(1), Duration.ofSeconds(2), Duration.ofSeconds(4), Duration.ofSeconds(8)},
            Duration.ofSeconds(2));

    public CrmNotificationAdapter(ObjectMapper mapper,
                                  @Value("${notification.providers.crm-base-url:http://127.0.0.1:19082}") String baseUrl) {
        this.mapper = mapper;
        this.baseUrl = baseUrl;
        this.successEvaluator = new CrmSuccessEvaluator(mapper);
        this.failureClassifier = new CrmFailureClassifier(mapper);
        this.statusEvaluator = new JsonOperationStatusEvaluator(mapper);
    }

    @Override
    public ProviderKey supports() { return new ProviderKey(Scene.SUBSCRIPTION_PAID, VENDOR); }

    @Override
    public String operation() { return "updateContactStatus"; }

    @Override
    public OutboundRequest buildRequest(NotificationTask task) {
        Map<String, Object> payload = JsonSupport.object(mapper, task.getPayload());
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("status", "PAID_SUBSCRIBER");
        body.put("subscriptionNo", payload.get("subscriptionNo"));
        Map<String, String> headers = new LinkedHashMap<String, String>();
        headers.put("Authorization", "Bearer demo-crm-token");
        headers.put("X-Request-Id", task.getDownstreamRequestId());
        headers.put("Content-Type", "application/json");
        return new OutboundRequest("PATCH", baseUrl + "/api/contacts/" + encode(String.valueOf(payload.get("userId"))) +
                "/status", headers, JsonSupport.json(mapper, body));
    }

    @Override
    public OutboundRequest buildStatusQuery(NotificationTask task) {
        Map<String, String> headers = new LinkedHashMap<String, String>();
        headers.put("Authorization", "Bearer demo-crm-token");
        return new OutboundRequest("GET", baseUrl + "/api/operations/" + encode(task.getDownstreamRequestId()),
                headers, null);
    }

    @Override public SuccessEvaluator successEvaluator() { return successEvaluator; }
    @Override public FailureClassifier failureClassifier() { return failureClassifier; }
    @Override public OperationStatusEvaluator operationStatusEvaluator() { return statusEvaluator; }
    @Override public DeliveryPolicy deliveryPolicy() { return policy; }

    private static String encode(String value) {
        try { return URLEncoder.encode(value, "UTF-8"); }
        catch (Exception error) { throw new IllegalArgumentException(error); }
    }
}
