package com.rcjabin.notification.support;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rcjabin.notification.domain.NotificationCommand;
import com.rcjabin.notification.domain.Scene;
import com.rcjabin.notification.gateway.RawHttpResponse;

import java.time.Instant;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class TestData {
    private TestData() {}

    public static NotificationCommand command(Scene scene, String vendor, String key) {
        NotificationCommand command = new NotificationCommand();
        command.setScene(scene);
        command.setVendor(vendor);
        command.setIdempotencyKey(key);
        command.setOccurredAt(Instant.parse("2026-07-14T02:00:00Z"));
        Map<String, Object> payload = new LinkedHashMap<String, Object>();
        if (scene == Scene.USER_REGISTERED_FROM_AD) {
            payload.put("clickId", "CLICK-1");
            payload.put("userId", "USER-1");
            payload.put("registeredAt", 1783994400L);
        } else if (scene == Scene.SUBSCRIPTION_PAID) {
            payload.put("userId", "USER-1");
            payload.put("subscriptionNo", "SUB-1");
        } else {
            payload.put("orderId", "ORDER-1");
            payload.put("sku", "SKU-1");
            payload.put("quantity", 2);
        }
        command.setPayload(payload);
        return command;
    }

    public static RawHttpResponse json(int status, String body) {
        return new RawHttpResponse(status, Collections.<String, List<String>>emptyMap(), body);
    }

    public static RawHttpResponse json(int status, String body, String header, String value) {
        Map<String, List<String>> headers = new LinkedHashMap<String, List<String>>();
        headers.put(header, Arrays.asList(value));
        return new RawHttpResponse(status, headers, body);
    }
}
