package com.rcjabin.notification.provider;

import com.rcjabin.notification.domain.Scene;

import java.util.Objects;

public final class ProviderKey {
    private final Scene scene;
    private final String vendor;

    public ProviderKey(Scene scene, String vendor) {
        this.scene = scene;
        this.vendor = vendor;
    }

    public Scene getScene() { return scene; }
    public String getVendor() { return vendor; }

    @Override
    public boolean equals(Object other) {
        if (this == other) return true;
        if (!(other instanceof ProviderKey)) return false;
        ProviderKey that = (ProviderKey) other;
        return scene == that.scene && Objects.equals(vendor, that.vendor);
    }

    @Override
    public int hashCode() {
        return Objects.hash(scene, vendor);
    }
}
