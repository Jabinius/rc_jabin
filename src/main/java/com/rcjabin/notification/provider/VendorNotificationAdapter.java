package com.rcjabin.notification.provider;

import com.rcjabin.notification.domain.NotificationTask;
import com.rcjabin.notification.gateway.OutboundRequest;

public interface VendorNotificationAdapter {
    ProviderKey supports();
    String operation();
    OutboundRequest buildRequest(NotificationTask task);
    OutboundRequest buildStatusQuery(NotificationTask task);
    SuccessEvaluator successEvaluator();
    FailureClassifier failureClassifier();
    OperationStatusEvaluator operationStatusEvaluator();
    DeliveryPolicy deliveryPolicy();
}
