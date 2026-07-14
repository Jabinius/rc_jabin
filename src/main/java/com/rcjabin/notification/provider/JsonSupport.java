package com.rcjabin.notification.provider;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.Collections;
import java.util.Map;

final class JsonSupport {
    private JsonSupport() {}

    static Map<String, Object> object(ObjectMapper mapper, String json) {
        try {
            return mapper.readValue(json, new TypeReference<Map<String, Object>>() {});
        } catch (Exception error) {
            return Collections.emptyMap();
        }
    }

    static String string(Map<String, Object> value, String key) {
        Object result = value.get(key);
        return result == null ? null : String.valueOf(result);
    }

    static String json(ObjectMapper mapper, Object value) {
        try {
            return mapper.writeValueAsString(value);
        } catch (Exception error) {
            throw new IllegalArgumentException("无法生成供应商请求", error);
        }
    }
}
