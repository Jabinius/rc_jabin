package com.rcjabin.notification.gateway;

import java.util.LinkedHashMap;
import java.util.Map;

public final class OutboundRequest {
    private final String method;
    private final String url;
    private final Map<String, String> headers;
    private final String body;

    public OutboundRequest(String method, String url, Map<String, String> headers, String body) {
        this.method = method;
        this.url = url;
        this.headers = new LinkedHashMap<String, String>(headers);
        this.body = body;
    }

    public String getMethod() { return method; }
    public String getUrl() { return url; }
    public Map<String, String> getHeaders() { return new LinkedHashMap<String, String>(headers); }
    public String getBody() { return body; }
}
