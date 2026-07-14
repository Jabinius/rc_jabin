package com.rcjabin.notification.provider;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rcjabin.notification.gateway.RawHttpResponse;

import java.util.Map;

public final class AdSuccessEvaluator implements SuccessEvaluator {
    private final ObjectMapper mapper;

    public AdSuccessEvaluator(ObjectMapper mapper) { this.mapper = mapper; }

    @Override
    public boolean isSuccess(RawHttpResponse response) {
        return response.getStatus() == 200 && "0".equals(successCode(response));
    }

    @Override
    public String successCode(RawHttpResponse response) {
        Map<String, Object> body = JsonSupport.object(mapper, response.getBody());
        return JsonSupport.string(body, "code");
    }
}
