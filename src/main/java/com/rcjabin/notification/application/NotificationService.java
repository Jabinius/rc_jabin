package com.rcjabin.notification.application;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.rcjabin.notification.audit.AuditSanitizer;
import com.rcjabin.notification.domain.AcceptResult;
import com.rcjabin.notification.domain.NotificationCommand;
import com.rcjabin.notification.domain.NotificationTask;
import com.rcjabin.notification.domain.Scene;
import com.rcjabin.notification.persistence.NotificationRepository;
import com.rcjabin.notification.persistence.OrderRepository;
import com.rcjabin.notification.provider.VendorAdapterRegistry;
import com.rcjabin.notification.provider.VendorNotificationAdapter;
import com.rcjabin.notification.scheduler.SchedulerSignal;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;

@Service
public class NotificationService {
    private final NotificationRepository repository;
    private final OrderRepository orderRepository;
    private final VendorAdapterRegistry registry;
    private final SchedulerSignal schedulerSignal;
    private final ObjectMapper canonicalMapper;
    private final AuditSanitizer sanitizer;
    private final Clock clock;

    public NotificationService(NotificationRepository repository, OrderRepository orderRepository,
                               VendorAdapterRegistry registry, SchedulerSignal schedulerSignal,
                               ObjectMapper mapper, Clock clock) {
        this.repository = repository;
        this.orderRepository = orderRepository;
        this.registry = registry;
        this.schedulerSignal = schedulerSignal;
        this.canonicalMapper = mapper.copy().configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true);
        this.sanitizer = new AuditSanitizer(canonicalMapper);
        this.clock = clock;
    }

    public AcceptResult accept(NotificationCommand command) {
        validate(command);
        VendorNotificationAdapter adapter = registry.require(command.getScene(), command.getVendor());
        String payloadJson = write(command.getPayload());
        String fingerprint = sanitizer.sha256(payloadJson);
        Instant now = clock.instant();
        if (command.getScene() == Scene.PURCHASE_INVENTORY) {
            orderRepository.createPaidOrder(required(command.getPayload(), "orderId"), now);
        }
        AcceptResult result = repository.createOrGet(command, payloadJson, fingerprint,
                adapter.deliveryPolicy().getMaxAttempts(), now);
        if (result.isCreated()) {
            schedulerSignal.signal();
        }
        return result;
    }

    public Optional<NotificationTask> find(String id) {
        return repository.findById(id);
    }

    private void validate(NotificationCommand command) {
        if (command == null || command.getScene() == null) {
            throw new IllegalArgumentException("scene 不能为空");
        }
        if (blank(command.getVendor())) {
            throw new IllegalArgumentException("vendor 不能为空");
        }
        if (blank(command.getIdempotencyKey())) {
            throw new IllegalArgumentException("idempotencyKey 不能为空");
        }
        if (command.getPayload() == null) {
            throw new IllegalArgumentException("payload 不能为空");
        }
        if (command.getScene() == Scene.USER_REGISTERED_FROM_AD) {
            required(command.getPayload(), "clickId");
            required(command.getPayload(), "userId");
        } else if (command.getScene() == Scene.SUBSCRIPTION_PAID) {
            required(command.getPayload(), "userId");
            required(command.getPayload(), "subscriptionNo");
        } else if (command.getScene() == Scene.PURCHASE_INVENTORY) {
            required(command.getPayload(), "orderId");
            required(command.getPayload(), "sku");
            String quantity = required(command.getPayload(), "quantity");
            if (Integer.parseInt(quantity) <= 0) {
                throw new IllegalArgumentException("quantity 必须大于 0");
            }
        }
    }

    private String write(Object value) {
        try {
            return canonicalMapper.writeValueAsString(value);
        } catch (Exception error) {
            throw new IllegalArgumentException("payload 无法序列化", error);
        }
    }

    private static String required(Map<String, Object> payload, String key) {
        Object value = payload.get(key);
        if (value == null || String.valueOf(value).trim().isEmpty()) {
            throw new IllegalArgumentException(key + " 不能为空");
        }
        return String.valueOf(value);
    }

    private static boolean blank(String value) {
        return value == null || value.trim().isEmpty();
    }
}
