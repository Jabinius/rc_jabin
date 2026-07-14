package com.rcjabin.notification.provider;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rcjabin.notification.gateway.RawHttpResponse;

import java.util.Map;

public final class InventorySuccessEvaluator implements SuccessEvaluator {
    private final ObjectMapper mapper;

    public InventorySuccessEvaluator(ObjectMapper mapper) { this.mapper = mapper; }

    @Override
    public boolean isSuccess(RawHttpResponse response) {
        Map<String, Object> body = JsonSupport.object(mapper, response.getBody());
        return response.getStatus() == 200 && "APPLIED".equals(JsonSupport.string(body, "result"));
    }

    @Override
    public String successCode(RawHttpResponse response) {
        Map<String, Object> body = JsonSupport.object(mapper, response.getBody());
        return JsonSupport.string(body, "result");
    }
}
