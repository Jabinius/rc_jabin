package com.rcjabin.notification.provider;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rcjabin.notification.domain.DeliveryEvaluation;
import com.rcjabin.notification.domain.FailureCategory;
import com.rcjabin.notification.gateway.RawHttpResponse;

import java.util.Map;

public final class AdFailureClassifier implements FailureClassifier {
    private final ObjectMapper mapper;

    public AdFailureClassifier(ObjectMapper mapper) { this.mapper = mapper; }

    @Override
    public DeliveryEvaluation classify(RawHttpResponse response) {
        if (response.getStatus() == 429) {
            return DeliveryEvaluation.retryable(FailureCategory.RATE_LIMITED, "429", "广告供应商限流");
        }
        if (response.getStatus() >= 500) {
            return DeliveryEvaluation.retryable(FailureCategory.HTTP_TRANSIENT,
                    String.valueOf(response.getStatus()), "广告供应商服务异常");
        }
        if (response.getStatus() == 401 || response.getStatus() == 403) {
            return DeliveryEvaluation.permanent(FailureCategory.AUTHENTICATION,
                    String.valueOf(response.getStatus()), "广告供应商鉴权失败");
        }
        Map<String, Object> body = JsonSupport.object(mapper, response.getBody());
        String code = JsonSupport.string(body, "code");
        if ("1008".equals(code)) {
            return DeliveryEvaluation.retryable(FailureCategory.BUSINESS_TRANSIENT, code, "广告供应商繁忙");
        }
        if ("4001".equals(code)) {
            return DeliveryEvaluation.permanent(FailureCategory.BUSINESS_PERMANENT, code, "click id 无效");
        }
        if (code == null) {
            return DeliveryEvaluation.retryable(FailureCategory.PROTOCOL_ERROR, null, "广告响应缺少业务码");
        }
        return DeliveryEvaluation.permanent(FailureCategory.HTTP_PERMANENT, code, "广告调用失败");
    }
}
