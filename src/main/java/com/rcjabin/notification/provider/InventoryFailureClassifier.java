package com.rcjabin.notification.provider;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rcjabin.notification.domain.DeliveryEvaluation;
import com.rcjabin.notification.domain.FailureCategory;
import com.rcjabin.notification.gateway.RawHttpResponse;

import java.util.Map;

public final class InventoryFailureClassifier implements FailureClassifier {
    private final ObjectMapper mapper;

    public InventoryFailureClassifier(ObjectMapper mapper) { this.mapper = mapper; }

    @Override
    public DeliveryEvaluation classify(RawHttpResponse response) {
        if (response.getStatus() == 202 && "true".equalsIgnoreCase(response.firstHeader("X-Accepted"))) {
            return DeliveryEvaluation.unknown(FailureCategory.OUTCOME_UNKNOWN, "ACCEPTED", "库存操作仍在处理");
        }
        if (response.getStatus() == 429) {
            return DeliveryEvaluation.retryable(FailureCategory.RATE_LIMITED, "429", "库存供应商限流");
        }
        if (response.getStatus() >= 500) {
            return DeliveryEvaluation.retryable(FailureCategory.HTTP_TRANSIENT,
                    String.valueOf(response.getStatus()), "库存供应商服务异常");
        }
        if (response.getStatus() == 401 || response.getStatus() == 403) {
            return DeliveryEvaluation.permanent(FailureCategory.AUTHENTICATION,
                    String.valueOf(response.getStatus()), "库存供应商鉴权失败");
        }
        Map<String, Object> body = JsonSupport.object(mapper, response.getBody());
        String result = JsonSupport.string(body, "result");
        if ("DUPLICATE_REQUEST".equals(result)) {
            return DeliveryEvaluation.unknown(FailureCategory.OUTCOME_UNKNOWN, result, "需要查询原库存请求");
        }
        if ("BUSY".equals(result)) {
            return DeliveryEvaluation.retryable(FailureCategory.BUSINESS_TRANSIENT, result, "库存服务繁忙");
        }
        if ("INSUFFICIENT_STOCK".equals(result) || "SKU_NOT_FOUND".equals(result)) {
            return DeliveryEvaluation.permanent(FailureCategory.BUSINESS_PERMANENT, result, "库存业务拒绝");
        }
        if (body.isEmpty()) {
            return DeliveryEvaluation.retryable(FailureCategory.PROTOCOL_ERROR, null, "库存响应无法解析");
        }
        return DeliveryEvaluation.permanent(FailureCategory.HTTP_PERMANENT, result, "库存调用失败");
    }
}
