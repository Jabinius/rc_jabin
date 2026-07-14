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
public class AdNotificationAdapter implements VendorNotificationAdapter {
    public static final String VENDOR = "ad-demo";
    private final ObjectMapper mapper;
    private final String baseUrl;
    private final SuccessEvaluator successEvaluator;
    private final FailureClassifier failureClassifier;
    private final OperationStatusEvaluator statusEvaluator;
    private final DeliveryPolicy policy = new DeliveryPolicy(5, 3,
            new Duration[]{Duration.ofSeconds(1), Duration.ofSeconds(2), Duration.ofSeconds(4), Duration.ofSeconds(8)},
            Duration.ofSeconds(2));

    public AdNotificationAdapter(ObjectMapper mapper,
                                 @Value("${notification.providers.ad-base-url:http://127.0.0.1:19081}") String baseUrl) {
        this.mapper = mapper;
        this.baseUrl = baseUrl;
        this.successEvaluator = new AdSuccessEvaluator(mapper);
        this.failureClassifier = new AdFailureClassifier(mapper);
        this.statusEvaluator = new JsonOperationStatusEvaluator(mapper);
    }

    @Override
    public ProviderKey supports() { return new ProviderKey(Scene.USER_REGISTERED_FROM_AD, VENDOR); }

    @Override
    public String operation() { return "registerConversion"; }

    @Override
    public OutboundRequest buildRequest(NotificationTask task) {
        Map<String, Object> payload = JsonSupport.object(mapper, task.getPayload());
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("click_id", payload.get("clickId"));
        body.put("user_ref", payload.get("userId"));
        body.put("registered_at", payload.get("registeredAt"));
        Map<String, String> headers = new LinkedHashMap<String, String>();
        headers.put("X-Api-Key", "demo-ad-secret");
        headers.put("Idempotency-Key", task.getDownstreamRequestId());
        headers.put("Content-Type", "application/json");
        return new OutboundRequest("POST", baseUrl + "/v1/conversions/register", headers,
                JsonSupport.json(mapper, body));
    }

    @Override
    public OutboundRequest buildStatusQuery(NotificationTask task) {
        Map<String, String> headers = new LinkedHashMap<String, String>();
        headers.put("X-Api-Key", "demo-ad-secret");
        return new OutboundRequest("GET", baseUrl + "/v1/conversions/status?request_id=" +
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
}
