package com.rcjabin.notification.gateway;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rcjabin.notification.audit.AuditLogger;
import com.rcjabin.notification.audit.AuditSanitizer;
import com.rcjabin.notification.domain.NotificationTask;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

@Component
public class DefaultOutboundHttpGateway implements OutboundHttpGateway {
    private final HttpTransport transport;
    private final AuditLogger auditLogger;
    private final AuditSanitizer sanitizer;

    public DefaultOutboundHttpGateway(HttpTransport transport, AuditLogger auditLogger, ObjectMapper mapper) {
        this.transport = transport;
        this.auditLogger = auditLogger;
        this.sanitizer = new AuditSanitizer(mapper);
    }

    @Override
    public RawHttpResponse execute(NotificationTask task, String operation, boolean statusQuery, OutboundRequest request) {
        long started = System.nanoTime();
        RawHttpResponse response = null;
        TransportException transportError = null;
        try {
            response = transport.execute(request);
            return response;
        } catch (TransportException error) {
            transportError = error;
            throw error;
        } finally {
            Map<String, Object> event = new LinkedHashMap<String, Object>();
            event.put("timestamp", Instant.now().toString());
            event.put("event", statusQuery ? "external_api_status_query" : "external_api_attempt");
            event.put("notificationId", task.getId());
            event.put("scene", task.getScene().name());
            event.put("vendor", task.getVendor());
            event.put("operation", operation);
            event.put("endpointId", task.getVendor() + "." + operation);
            event.put("httpMethod", request.getMethod());
            event.put("attempt", statusQuery ? task.getQueryAttemptCount() : task.getAttemptCount());
            event.put("durationMs", (System.nanoTime() - started) / 1_000_000L);
            event.put("httpStatus", response == null ? null : response.getStatus());
            event.put("requestHeaders", sanitizer.sanitizeHeaders(request.getHeaders()));
            event.put("requestBody", sanitizer.sanitizeBody(request.getBody()));
            event.put("requestDigest", sanitizer.sha256(request.getBody() == null ? "" : request.getBody()));
            event.put("responseBody", response == null ? null : sanitizer.sanitizeBody(response.getBody()));
            event.put("errorType", transportError == null ? null : transportError.getClass().getSimpleName());
            event.put("outcomeUnknown", transportError != null && transportError.isOutcomeUnknown());
            auditLogger.write(event);
        }
    }
}
