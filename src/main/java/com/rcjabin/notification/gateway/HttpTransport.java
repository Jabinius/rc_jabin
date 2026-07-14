package com.rcjabin.notification.gateway;

public interface HttpTransport {
    RawHttpResponse execute(OutboundRequest request);
}
