package com.rcjabin.notification.provider;

import com.rcjabin.notification.domain.OperationState;
import com.rcjabin.notification.gateway.RawHttpResponse;

public interface OperationStatusEvaluator {
    OperationState evaluate(RawHttpResponse response);
}
