package com.rcjabin.notification.provider;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rcjabin.notification.domain.DeliveryEvaluation;
import com.rcjabin.notification.domain.FailureCategory;
import com.rcjabin.notification.gateway.RawHttpResponse;

import java.util.Map;

public final class CrmFailureClassifier implements FailureClassifier {
    private final ObjectMapper mapper;

    public CrmFailureClassifier(ObjectMapper mapper) { this.mapper = mapper; }

    @Override
    public DeliveryEvaluation classify(RawHttpResponse response) {
        if (response.getStatus() == 429) {
            return DeliveryEvaluation.retryable(FailureCategory.RATE_LIMITED, "429", "CRM 限流");
        }
        if (response.getStatus() >= 500) {
            return DeliveryEvaluation.retryable(FailureCategory.HTTP_TRANSIENT,
                    String.valueOf(response.getStatus()), "CRM 服务异常");
        }
        if (response.getStatus() == 401 || response.getStatus() == 403) {
            return DeliveryEvaluation.permanent(FailureCategory.AUTHENTICATION,
                    String.valueOf(response.getStatus()), "CRM 鉴权失败");
        }
        Map<String, Object> body = JsonSupport.object(mapper, response.getBody());
        String code = nestedErrorCode(body);
        if ("TEMPORARY_LOCK".equals(code)) {
            return DeliveryEvaluation.retryable(FailureCategory.BUSINESS_TRANSIENT, code, "CRM Contact 暂时锁定");
        }
        if ("CONTACT_NOT_FOUND".equals(code)) {
            return DeliveryEvaluation.permanent(FailureCategory.BUSINESS_PERMANENT, code, "CRM Contact 不存在");
        }
        if (body.isEmpty()) {
            return DeliveryEvaluation.retryable(FailureCategory.PROTOCOL_ERROR, null, "CRM 响应无法解析");
        }
        return DeliveryEvaluation.permanent(FailureCategory.HTTP_PERMANENT, code, "CRM 调用失败");
    }

    private String nestedErrorCode(Map<String, Object> body) {
        Object error = body.get("error");
        return error instanceof Map ? JsonSupport.string((Map<String, Object>) error, "code") : null;
    }
}
