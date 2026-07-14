package com.rcjabin.notification.gateway;

import com.rcjabin.notification.domain.NotificationTask;

public interface OutboundHttpGateway {
    RawHttpResponse execute(NotificationTask task, String operation, boolean statusQuery, OutboundRequest request);
}
