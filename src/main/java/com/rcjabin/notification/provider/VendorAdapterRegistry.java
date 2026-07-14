package com.rcjabin.notification.provider;

import com.rcjabin.notification.domain.Scene;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Component
public class VendorAdapterRegistry {
    private final Map<ProviderKey, VendorNotificationAdapter> adapters =
            new LinkedHashMap<ProviderKey, VendorNotificationAdapter>();

    public VendorAdapterRegistry(List<VendorNotificationAdapter> adapters) {
        for (VendorNotificationAdapter adapter : adapters) {
            if (adapter.successEvaluator() == null || adapter.failureClassifier() == null ||
                    adapter.operationStatusEvaluator() == null || adapter.deliveryPolicy() == null ||
                    adapter.operation() == null || adapter.operation().trim().isEmpty()) {
                throw new IllegalStateException("供应商适配器契约不完整: " + adapter.supports().getVendor());
            }
            VendorNotificationAdapter existing = this.adapters.put(adapter.supports(), adapter);
            if (existing != null) {
                throw new IllegalStateException("供应商适配器重复注册: " + adapter.supports().getVendor());
            }
        }
    }

    public VendorNotificationAdapter require(Scene scene, String vendor) {
        VendorNotificationAdapter adapter = adapters.get(new ProviderKey(scene, vendor));
        if (adapter == null) {
            throw new IllegalArgumentException("未注册的供应商场景: " + scene + "/" + vendor);
        }
        return adapter;
    }
}
