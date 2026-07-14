package com.rcjabin.notification.provider;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.rcjabin.notification.gateway.RawHttpResponse;

import java.util.Map;

public final class CrmSuccessEvaluator implements SuccessEvaluator {
    private final ObjectMapper mapper;

    public CrmSuccessEvaluator(ObjectMapper mapper) { this.mapper = mapper; }

    @Override
    public boolean isSuccess(RawHttpResponse response) {
        Map<String, Object> body = JsonSupport.object(mapper, response.getBody());
        if (response.getStatus() == 200 && Boolean.TRUE.equals(body.get("success"))) {
            return true;
        }
        if (response.getStatus() == 409) {
            try {
                JsonNode error = mapper.readTree(response.getBody()).path("error");
                return "ALREADY_IN_STATUS".equals(error.path("code").asText());
            } catch (Exception ignored) {
                return false;
            }
        }
        return false;
    }

    @Override
    public String successCode(RawHttpResponse response) {
        return response.getStatus() == 409 ? "ALREADY_IN_STATUS" : "SUCCESS";
    }
}
