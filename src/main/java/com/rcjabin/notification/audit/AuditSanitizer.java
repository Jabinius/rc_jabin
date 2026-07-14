package com.rcjabin.notification.audit;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class AuditSanitizer {
    private static final int MAX_BODY_LENGTH = 2048;
    private final ObjectMapper mapper;

    public AuditSanitizer(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    public Map<String, String> sanitizeHeaders(Map<String, String> headers) {
        Map<String, String> sanitized = new LinkedHashMap<String, String>();
        for (Map.Entry<String, String> entry : headers.entrySet()) {
            String key = entry.getKey();
            sanitized.put(key, isSecretKey(key) ? "***" : entry.getValue());
        }
        return sanitized;
    }

    public String sanitizeBody(String body) {
        if (body == null) {
            return null;
        }
        String sanitized = body;
        try {
            Object value = mapper.readValue(body, Object.class);
            sanitized = mapper.writeValueAsString(sanitizeValue(value));
        } catch (Exception ignored) {
            sanitized = maskFormBody(body);
        }
        if (sanitized.length() > MAX_BODY_LENGTH) {
            return sanitized.substring(0, MAX_BODY_LENGTH) + "...[truncated]";
        }
        return sanitized;
    }

    public String sha256(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder output = new StringBuilder();
            for (byte current : hash) {
                output.append(String.format("%02x", current));
            }
            return output.toString();
        } catch (Exception error) {
            throw new IllegalStateException(error);
        }
    }

    private Object sanitizeValue(Object value) {
        if (value instanceof Map) {
            Map<?, ?> source = (Map<?, ?>) value;
            Map<String, Object> target = new LinkedHashMap<String, Object>();
            for (Map.Entry<?, ?> entry : source.entrySet()) {
                String key = String.valueOf(entry.getKey());
                target.put(key, isSensitiveKey(key) ? "***" : sanitizeValue(entry.getValue()));
            }
            return target;
        }
        if (value instanceof List) {
            List<Object> target = new ArrayList<Object>();
            for (Object item : (List<?>) value) {
                target.add(sanitizeValue(item));
            }
            return target;
        }
        return value;
    }

    private String maskFormBody(String body) {
        String[] pairs = body.split("&");
        StringBuilder result = new StringBuilder();
        for (String pair : pairs) {
            if (result.length() > 0) {
                result.append('&');
            }
            int separator = pair.indexOf('=');
            if (separator < 0) {
                result.append(pair);
                continue;
            }
            String key = pair.substring(0, separator);
            result.append(key).append('=').append(isSensitiveKey(key) ? "***" : pair.substring(separator + 1));
        }
        return result.toString();
    }

    private boolean isSecretKey(String key) {
        String normalized = key.toLowerCase(Locale.ROOT);
        return normalized.contains("authorization") || normalized.contains("api-key") ||
                normalized.contains("apikey") || normalized.contains("signature") ||
                normalized.contains("cookie") || normalized.contains("token");
    }

    private boolean isSensitiveKey(String key) {
        String normalized = key.toLowerCase(Locale.ROOT);
        return isSecretKey(key) || normalized.contains("phone") || normalized.contains("mobile") ||
                normalized.contains("email") || normalized.contains("name") || normalized.contains("address");
    }
}
