package com.rcjabin.notification.persistence;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

@Repository
public class JdbcOrderRepository implements OrderRepository {
    private final JdbcTemplate jdbc;

    public JdbcOrderRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void createPaidOrder(String orderId, Instant now) {
        try {
            jdbc.update("INSERT INTO demo_order (order_id, status, failure_reason, compensation_key, version, updated_at) " +
                            "VALUES (?, 'PAID', NULL, NULL, 0, ?)",
                    orderId, Timestamp.from(now));
        } catch (DuplicateKeyException ignored) {
            // The demo order fixture is idempotent by order id.
        }
    }

    @Override
    public boolean markInventoryFailed(String orderId, String reason, String compensationKey, Instant now) {
        int changed = jdbc.update("UPDATE demo_order SET status = 'INVENTORY_FAILED', failure_reason = ?, " +
                        "compensation_key = ?, version = version + 1, updated_at = ? " +
                        "WHERE order_id = ? AND status = 'PAID'",
                reason, compensationKey, Timestamp.from(now), orderId);
        if (changed == 1) {
            return true;
        }
        List<String> existing = jdbc.query("SELECT status FROM demo_order WHERE order_id = ? AND compensation_key = ?",
                (rs, rowNum) -> rs.getString(1), orderId, compensationKey);
        return !existing.isEmpty() && "INVENTORY_FAILED".equals(existing.get(0));
    }

    @Override
    public Optional<String> findStatus(String orderId) {
        List<String> values = jdbc.query("SELECT status FROM demo_order WHERE order_id = ?",
                (rs, rowNum) -> rs.getString(1), orderId);
        return values.isEmpty() ? Optional.<String>empty() : Optional.of(values.get(0));
    }
}
