package com.rcjabin.notification.provider;

import java.time.Duration;

public final class DeliveryPolicy {
    private final int maxAttempts;
    private final int maxQueryAttempts;
    private final Duration[] retryDelays;
    private final Duration queryDelay;

    public DeliveryPolicy(int maxAttempts, int maxQueryAttempts, Duration[] retryDelays, Duration queryDelay) {
        this.maxAttempts = maxAttempts;
        this.maxQueryAttempts = maxQueryAttempts;
        this.retryDelays = retryDelays.clone();
        this.queryDelay = queryDelay;
    }

    public int getMaxAttempts() { return maxAttempts; }
    public int getMaxQueryAttempts() { return maxQueryAttempts; }

    public Duration retryDelay(int completedAttempts, String stableRequestId) {
        int index = Math.max(0, Math.min(completedAttempts - 1, retryDelays.length - 1));
        Duration base = retryDelays[index];
        long jitterRangeMillis = Math.max(1L, base.toMillis() / 5L);
        long seed = 31L * stableRequestId.hashCode() + completedAttempts;
        long jitterMillis = Math.floorMod(seed, jitterRangeMillis + 1L);
        return base.plusMillis(jitterMillis);
    }

    public Duration getQueryDelay() { return queryDelay; }
}
