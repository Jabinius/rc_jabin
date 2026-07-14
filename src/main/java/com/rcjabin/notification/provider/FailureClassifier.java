package com.rcjabin.notification.provider;

import com.rcjabin.notification.domain.DeliveryEvaluation;
import com.rcjabin.notification.gateway.RawHttpResponse;

public interface FailureClassifier {
    DeliveryEvaluation classify(RawHttpResponse response);
}
