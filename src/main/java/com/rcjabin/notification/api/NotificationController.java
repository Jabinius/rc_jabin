package com.rcjabin.notification.api;

import com.rcjabin.notification.application.BatchReplayService;
import com.rcjabin.notification.application.NotificationService;
import com.rcjabin.notification.domain.AcceptResult;
import com.rcjabin.notification.domain.IdempotencyConflictException;
import com.rcjabin.notification.domain.NotificationCommand;
import com.rcjabin.notification.domain.NotificationTask;
import com.rcjabin.notification.domain.TaskStatus;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

@RestController
@RequestMapping("/internal/notifications")
public class NotificationController {
    private final NotificationService notifications;
    private final BatchReplayService replayService;

    public NotificationController(NotificationService notifications, BatchReplayService replayService) {
        this.notifications = notifications;
        this.replayService = replayService;
    }

    @PostMapping
    public ResponseEntity<Map<String, Object>> accept(@RequestBody NotificationCommand command) {
        AcceptResult result = notifications.accept(command);
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("notificationId", result.getNotificationId());
        body.put("status", "ACCEPTED");
        body.put("created", result.isCreated());
        body.put("statusUrl", "/internal/notifications/" + result.getNotificationId());
        return ResponseEntity.accepted()
                .location(URI.create("/internal/notifications/" + result.getNotificationId()))
                .body(body);
    }

    @GetMapping("/{id}")
    public ResponseEntity<Map<String, Object>> status(@PathVariable String id) {
        NotificationTask task = notifications.find(id).orElse(null);
        if (task == null) return ResponseEntity.notFound().build();
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("notificationId", task.getId());
        body.put("scene", task.getScene());
        body.put("vendor", task.getVendor());
        body.put("status", task.getStatus());
        body.put("attemptCount", task.getAttemptCount());
        body.put("queryAttemptCount", task.getQueryAttemptCount());
        body.put("nextActionAt", task.getNextActionAt());
        body.put("lastFailureCategory", task.getLastFailureCategory());
        body.put("lastError", task.getLastError());
        return ResponseEntity.ok(body);
    }

    @PostMapping("/replay")
    public ResponseEntity<BatchReplayService.ReplayResult> replay(
            @RequestParam String vendor,
            @RequestParam String operation,
            @RequestParam TaskStatus status,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to) {
        return ResponseEntity.ok(replayService.replay(vendor, operation, status, from, to));
    }

    @ExceptionHandler(IdempotencyConflictException.class)
    public ResponseEntity<Map<String, String>> conflict(IdempotencyConflictException error) {
        return error(HttpStatus.CONFLICT, error.getMessage());
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, String>> badRequest(IllegalArgumentException error) {
        return error(HttpStatus.BAD_REQUEST, error.getMessage());
    }

    private ResponseEntity<Map<String, String>> error(HttpStatus status, String message) {
        Map<String, String> body = new LinkedHashMap<String, String>();
        body.put("error", message);
        return ResponseEntity.status(status).body(body);
    }
}
