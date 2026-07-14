package com.rcjabin.notification.api;

import com.rcjabin.notification.support.CaseEvidence;
import com.rcjabin.notification.support.EvidenceContext;
import com.rcjabin.notification.support.EvidenceTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "notification.scheduler.enabled=false",
        "spring.datasource.url=jdbc:h2:mem:api-test;DB_CLOSE_DELAY=-1",
        "notification.audit-file=REPORT/evidence/audit-events.jsonl"
})
@AutoConfigureMockMvc
class NotificationApiVerificationTest extends EvidenceTest {
    @Autowired private MockMvc mvc;

    @Test
    @CaseEvidence(id = "API-202-ACCEPTED", requirements = {"R-ACCEPT", "R-202-SEMANTICS"}, scenario = "api",
            given = "内部业务系统提交合法异步通知", expected = "返回 202、任务编号、ACCEPTED 和状态查询 Location")
    void acceptedResponseUsesStandardAsyncSemantics() throws Exception {
        String body = "{\"scene\":\"USER_REGISTERED_FROM_AD\",\"vendor\":\"ad-demo\"," +
                "\"idempotencyKey\":\"api:accepted:1\",\"occurredAt\":\"2026-07-14T02:00:00Z\"," +
                "\"payload\":{\"clickId\":\"C1\",\"userId\":\"U1\",\"registeredAt\":1}}";
        MvcResult result = mvc.perform(post("/internal/notifications")
                        .contentType("application/json").content(body))
                .andExpect(status().isAccepted())
                .andExpect(header().exists("Location"))
                .andExpect(jsonPath("$.notificationId").isNotEmpty())
                .andExpect(jsonPath("$.status").value("ACCEPTED"))
                .andReturn();
        String location = result.getResponse().getHeader("Location");
        EvidenceContext.actual("httpStatus", result.getResponse().getStatus());
        EvidenceContext.actual("location", location);
        EvidenceContext.actual("body", result.getResponse().getContentAsString());
        assertTrue(location.startsWith("/internal/notifications/"));
    }
}
