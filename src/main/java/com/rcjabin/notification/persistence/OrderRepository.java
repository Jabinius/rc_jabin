package com.rcjabin.notification.persistence;

import java.time.Instant;
import java.util.Optional;

public interface OrderRepository {
    void createPaidOrder(String orderId, Instant now);
    boolean markInventoryFailed(String orderId, String reason, String compensationKey, Instant now);
    Optional<String> findStatus(String orderId);
}
