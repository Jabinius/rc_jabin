package com.rcjabin.notification.support;

import java.util.LinkedHashMap;
import java.util.Map;

public final class EvidenceContext {
    private static final ThreadLocal<Map<String, Object>> ACTUAL = new ThreadLocal<Map<String, Object>>();

    private EvidenceContext() {}

    static void start() {
        ACTUAL.set(new LinkedHashMap<String, Object>());
    }

    public static void actual(String key, Object value) {
        Map<String, Object> values = ACTUAL.get();
        if (values == null) throw new IllegalStateException("EvidenceContext 尚未初始化");
        values.put(key, value);
    }

    static Map<String, Object> finish() {
        Map<String, Object> values = ACTUAL.get();
        ACTUAL.remove();
        return values == null ? new LinkedHashMap<String, Object>() : values;
    }
}
