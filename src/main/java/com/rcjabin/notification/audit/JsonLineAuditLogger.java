package com.rcjabin.notification.audit;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.Map;

@Component
public class JsonLineAuditLogger implements AuditLogger {
    private final ObjectMapper mapper;
    private final Path path;

    public JsonLineAuditLogger(ObjectMapper mapper,
                               @Value("${notification.audit-file:./data/audit-events.jsonl}") String file) {
        this.mapper = mapper;
        this.path = Paths.get(file);
    }

    @Override
    public synchronized void write(Map<String, Object> event) {
        try {
            Path parent = path.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            String line = mapper.writeValueAsString(event) + System.lineSeparator();
            Files.write(path, line.getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE,
                    StandardOpenOption.APPEND);
        } catch (IOException error) {
            System.err.println("audit_write_failed type=" + error.getClass().getSimpleName());
        }
    }
}
