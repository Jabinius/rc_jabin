package com.rcjabin.notification.gateway;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class RawHttpResponse {
    private final int status;
    private final Map<String, List<String>> headers;
    private final String body;

    public RawHttpResponse(int status, Map<String, List<String>> headers, String body) {
        this.status = status;
        this.headers = new LinkedHashMap<String, List<String>>(headers);
        this.body = body;
    }

    public int getStatus() { return status; }
    public Map<String, List<String>> getHeaders() { return Collections.unmodifiableMap(headers); }
    public String getBody() { return body; }

    public String firstHeader(String name) {
        for (Map.Entry<String, List<String>> entry : headers.entrySet()) {
            if (entry.getKey() != null && entry.getKey().equalsIgnoreCase(name) && !entry.getValue().isEmpty()) {
                return entry.getValue().get(0);
            }
        }
        return null;
    }
}
