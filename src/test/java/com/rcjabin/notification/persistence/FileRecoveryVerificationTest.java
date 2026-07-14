package com.rcjabin.notification.persistence;

import com.rcjabin.notification.domain.AcceptResult;
import com.rcjabin.notification.domain.NotificationCommand;
import com.rcjabin.notification.domain.Scene;
import com.rcjabin.notification.domain.TaskStatus;
import com.rcjabin.notification.support.CaseEvidence;
import com.rcjabin.notification.support.EvidenceContext;
import com.rcjabin.notification.support.EvidenceTest;
import com.rcjabin.notification.support.TestData;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FileRecoveryVerificationTest extends EvidenceTest {
    @Test
    @CaseEvidence(id = "RECOVERY-FILE-H2", requirements = {"R-PERSIST", "R-RECOVERY"}, scenario = "recovery",
            given = "文件 H2 写入待执行任务后重新创建数据源和 Repository", expected = "任务保持 PENDING 并可继续读取")
    void fileDatabaseKeepsAcceptedTaskAcrossComponentRestart() throws Exception {
        Path directory = Files.createTempDirectory("notification-h2-");
        String url = "jdbc:h2:file:" + directory.resolve("tasks").toAbsolutePath() + ";DB_CLOSE_ON_EXIT=FALSE";
        try {
            JdbcDataSource firstDataSource = dataSource(url);
            new ResourceDatabasePopulator(new ClassPathResource("schema.sql")).execute(firstDataSource);
            JdbcNotificationRepository first = new JdbcNotificationRepository(new JdbcTemplate(firstDataSource));
            NotificationCommand command = TestData.command(Scene.USER_REGISTERED_FROM_AD, "ad-demo", "file:recovery");
            AcceptResult accepted = first.createOrGet(command, "{}", "fp", 5,
                    Instant.parse("2026-07-14T02:00:00Z"));

            JdbcDataSource secondDataSource = dataSource(url);
            JdbcNotificationRepository second = new JdbcNotificationRepository(new JdbcTemplate(secondDataSource));
            TaskStatus status = second.findById(accepted.getNotificationId()).get().getStatus();
            EvidenceContext.actual("notificationId", accepted.getNotificationId());
            EvidenceContext.actual("statusAfterRestart", status.name());
            assertEquals(TaskStatus.PENDING, status);
            assertTrue(second.findDue(Instant.parse("2026-07-14T02:00:00Z"), 10).size() == 1);
        } finally {
            deleteRecursively(directory);
        }
    }

    private JdbcDataSource dataSource(String url) {
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL(url);
        dataSource.setUser("sa");
        dataSource.setPassword("");
        return dataSource;
    }

    private void deleteRecursively(Path root) throws Exception {
        if (!Files.exists(root)) return;
        Files.walk(root).sorted(java.util.Comparator.reverseOrder()).forEach(path -> {
            try { Files.deleteIfExists(path); }
            catch (Exception error) { throw new RuntimeException(error); }
        });
    }
}
