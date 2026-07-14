package com.rcjabin.notification.provider;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rcjabin.notification.domain.OperationState;
import com.rcjabin.notification.gateway.RawHttpResponse;

import java.util.Map;

public final class JsonOperationStatusEvaluator implements OperationStatusEvaluator {
    private final ObjectMapper mapper;

    public JsonOperationStatusEvaluator(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    public OperationState evaluate(RawHttpResponse response) {
        if (response.getStatus() >= 500 || response.getStatus() == 429) {
            return OperationState.UNKNOWN;
        }
        Map<String, Object> body = JsonSupport.object(mapper, response.getBody());
        String status = JsonSupport.string(body, "status");
        if (status == null) {
            return OperationState.UNKNOWN;
        }
        try {
            return OperationState.valueOf(status);
        } catch (IllegalArgumentException invalid) {
            return OperationState.UNKNOWN;
        }
    }
}
