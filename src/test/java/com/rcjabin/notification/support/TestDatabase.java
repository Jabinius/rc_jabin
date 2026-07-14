package com.rcjabin.notification.support;

import com.rcjabin.notification.persistence.JdbcNotificationRepository;
import com.rcjabin.notification.persistence.JdbcOrderRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabase;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;

import java.util.UUID;

public final class TestDatabase implements AutoCloseable {
    private final EmbeddedDatabase database;
    public final JdbcTemplate jdbc;
    public final JdbcNotificationRepository notifications;
    public final JdbcOrderRepository orders;

    public TestDatabase() {
        database = new EmbeddedDatabaseBuilder()
                .setType(EmbeddedDatabaseType.H2)
                .setName("test_" + UUID.randomUUID().toString().replace("-", ""))
                .addScript("classpath:schema.sql")
                .build();
        jdbc = new JdbcTemplate(database);
        notifications = new JdbcNotificationRepository(jdbc);
        orders = new JdbcOrderRepository(jdbc);
    }

    @Override
    public void close() {
        database.shutdown();
    }
}
