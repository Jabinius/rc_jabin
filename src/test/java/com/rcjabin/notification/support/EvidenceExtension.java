package com.rcjabin.notification.support;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.api.extension.TestWatcher;

import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

public class EvidenceExtension implements BeforeEachCallback, TestWatcher {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Override
    public void beforeEach(ExtensionContext context) {
        EvidenceContext.start();
    }

    @Override
    public void testSuccessful(ExtensionContext context) {
        write(context, "PASS", null);
    }

    @Override
    public void testFailed(ExtensionContext context, Throwable cause) {
        write(context, "FAIL", cause);
    }

    @Override
    public void testAborted(ExtensionContext context, Throwable cause) {
        write(context, "INCOMPLETE", cause);
    }

    @Override
    public void testDisabled(ExtensionContext context, Optional<String> reason) {
        write(context, "INCOMPLETE", null);
    }

    private void write(ExtensionContext context, String result, Throwable error) {
        CaseEvidence metadata = context.getRequiredTestMethod().getAnnotation(CaseEvidence.class);
        if (metadata == null) return;
        Map<String, Object> evidence = new LinkedHashMap<String, Object>();
        evidence.put("caseId", metadata.id());
        evidence.put("requirementIds", Arrays.asList(metadata.requirements()));
        evidence.put("scenario", metadata.scenario());
        evidence.put("given", metadata.given());
        evidence.put("expected", metadata.expected());
        evidence.put("actual", EvidenceContext.finish());
        evidence.put("result", result);
        evidence.put("testClass", context.getRequiredTestClass().getName());
        evidence.put("testMethod", context.getRequiredTestMethod().getName());
        evidence.put("recordedAt", Instant.now().toString());
        if (error != null) {
            evidence.put("errorType", error.getClass().getName());
            evidence.put("errorMessage", error.getMessage());
        }
        Path directory = Paths.get("REPORT/evidence/cases");
        Path target = directory.resolve(metadata.id() + ".json");
        Path temporary = directory.resolve(metadata.id() + ".json.tmp");
        try {
            Files.createDirectories(directory);
            Files.write(temporary, MAPPER.writerWithDefaultPrettyPrinter().writeValueAsBytes(evidence));
            try {
                Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException unsupported) {
                Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (Exception io) {
            throw new IllegalStateException("无法写入 Case 证据 " + metadata.id(), io);
        }
    }
}
