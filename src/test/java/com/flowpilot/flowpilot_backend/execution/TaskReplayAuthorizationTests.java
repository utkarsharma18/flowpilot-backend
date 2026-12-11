package com.flowpilot.flowpilot_backend.execution;

import com.flowpilot.flowpilot_backend.DevApiTestSupport;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
@EnabledIfSystemProperty(named = "flowpilot.integration-tests", matches = "true")
@Transactional
class TaskReplayAuthorizationTests extends DevApiTestSupport {
    private static final String TEST_PASSWORD = "example password for tests";

    @Autowired private MockMvc mvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private PasswordEncoder passwords;

    @Test
    void replaysRequireCurrentTaskAssignmentAndCancellationPermission() throws Exception {
        UUID owner = UUID.randomUUID();
        UUID worker = UUID.randomUUID();
        String hash = passwords.encode(TEST_PASSWORD);
        String ownerToken = createAccountAndSignIn(owner, hash);
        String workerToken = createAccountAndSignIn(worker, hash);
        UUID org = UUID.fromString(JsonPath.<String>read(mvc.perform(post("/api/organizations")
                        .header(HttpHeaders.AUTHORIZATION, ownerToken).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Test Org\",\"slug\":\"test-" + owner + "\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.id"));
        UUID workerMembership = addMember(org, worker);
        UUID task = createTask(org, owner, worker);
        String path = "/api/organizations/" + org + "/tasks/" + task;
        String replayKey = UUID.randomUUID().toString();

        byte[] receipt = "Test receipt".getBytes(StandardCharsets.UTF_8);
        mvc.perform(multipart(path + "/attachments").file(new MockMultipartFile("file", "receipt.pdf",
                        "application/pdf", receipt)).header(HttpHeaders.AUTHORIZATION, workerToken))
                .andExpect(status().isUnsupportedMediaType());
        mvc.perform(multipart(path + "/attachments").file(new MockMultipartFile("file", "receipt.txt",
                        "text/plain", receipt)).header(HttpHeaders.AUTHORIZATION, workerToken))
                .andExpect(status().isNoContent());
        UUID attachment = jdbc.queryForObject("SELECT id FROM task_attachments WHERE task_id = ?", UUID.class, task);
        String attachmentPath = path + "/attachments/" + attachment;
        mvc.perform(get(attachmentPath).header(HttpHeaders.AUTHORIZATION, workerToken))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.APPLICATION_OCTET_STREAM))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(content().bytes(receipt));

        for (int attempt = 0; attempt < 2; attempt++) {
            mvc.perform(post(path + "/start").header(HttpHeaders.AUTHORIZATION, workerToken)
                            .header("Idempotency-Key", replayKey))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("IN_PROGRESS"));
        }
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM workflow_execution_events WHERE task_id = ? AND event_type = 'TASK_STARTED'
                """, Long.class, task)).isEqualTo(1);

        mvc.perform(put(path + "/assignment").header(HttpHeaders.AUTHORIZATION, workerToken)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"userId\":\"" + owner + "\"}"))
                .andExpect(status().isForbidden());
        mvc.perform(put(path + "/assignment").header(HttpHeaders.AUTHORIZATION, ownerToken)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"userId\":\"" + owner + "\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.assigneeUserId").value(owner.toString()));

        mvc.perform(post(path + "/start").header(HttpHeaders.AUTHORIZATION, workerToken)
                        .header("Idempotency-Key", replayKey))
                .andExpect(status().isNotFound());
        mvc.perform(get(attachmentPath).header(HttpHeaders.AUTHORIZATION, workerToken))
                .andExpect(status().isNotFound());
        mvc.perform(get(path).header(HttpHeaders.AUTHORIZATION, ownerToken))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("IN_PROGRESS"));

        String rolePath = "/api/organizations/" + org + "/members/" + workerMembership + "/roles/ADMIN";
        mvc.perform(put(rolePath).header(HttpHeaders.AUTHORIZATION, workerToken)).andExpect(status().isForbidden());
        mvc.perform(put(rolePath).header(HttpHeaders.AUTHORIZATION, ownerToken)).andExpect(status().isNoContent());
        UUID instance = jdbc.queryForObject("SELECT instance_id FROM tasks WHERE id = ?", UUID.class, task);
        String cancelPath = "/api/organizations/" + org + "/workflow-instances/" + instance + "/cancel";
        String cancelKey = UUID.randomUUID().toString();
        for (int attempt = 0; attempt < 2; attempt++) {
            mvc.perform(post(cancelPath).header(HttpHeaders.AUTHORIZATION, workerToken)
                            .header("Idempotency-Key", cancelKey))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CANCELLED"));
        }
        mvc.perform(delete(rolePath)
                .header(HttpHeaders.AUTHORIZATION, ownerToken)).andExpect(status().isNoContent());
        mvc.perform(post(cancelPath).header(HttpHeaders.AUTHORIZATION, workerToken)
                        .header("Idempotency-Key", cancelKey))
                .andExpect(status().isForbidden());
    }

    private String createAccountAndSignIn(UUID user, String hash) throws Exception {
        String email = user + "@example.test";
        jdbc.update("INSERT INTO users (id, email, password_hash, full_name) VALUES (?, ?, ?, ?)",
                user, email, hash, "Test Participant");
        String body = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"" + TEST_PASSWORD + "\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return "Bearer " + JsonPath.<String>read(body, "$.accessToken");
    }

    private UUID addMember(UUID org, UUID user) {
        UUID membership = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO organization_memberships (id, organization_id, user_id, status, joined_at)
                VALUES (?, ?, ?, 'ACTIVE', CURRENT_TIMESTAMP)
                """, membership, org, user);
        jdbc.update("""
                INSERT INTO membership_roles (organization_id, membership_id, role_id)
                SELECT organization_id, ?, id FROM roles WHERE organization_id = ? AND code = 'MEMBER'
                """, membership, org);
        return membership;
    }

    private UUID createTask(UUID org, UUID owner, UUID worker) {
        UUID template = UUID.randomUUID();
        UUID version = UUID.randomUUID();
        UUID instance = UUID.randomUUID();
        UUID node = UUID.randomUUID();
        UUID token = UUID.randomUUID();
        UUID task = UUID.randomUUID();
        jdbc.update("INSERT INTO workflow_templates (id, organization_id, name, created_by) VALUES (?, ?, ?, ?)",
                template, org, "Test Workflow", owner);
        jdbc.update("INSERT INTO workflow_template_versions (id, template_id, version_number) VALUES (?, ?, 1)",
                version, template);
        jdbc.update("""
                INSERT INTO workflow_nodes (id, template_version_id, node_key, node_type, name)
                VALUES (?, ?, 'work', 'TASK', 'Test Work')
                """, node, version);
        jdbc.update("""
                INSERT INTO workflow_instances (id, organization_id, template_id, template_version_id, started_by)
                VALUES (?, ?, ?, ?, ?)
                """, instance, org, template, version, owner);
        jdbc.update("""
                INSERT INTO execution_tokens (id, organization_id, instance_id, template_version_id, current_node_id)
                VALUES (?, ?, ?, ?, ?)
                """, token, org, instance, version, node);
        jdbc.update("""
                INSERT INTO tasks (id, organization_id, instance_id, template_version_id, token_id, node_id, assignee_user_id)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """, task, org, instance, version, token, node, worker);
        return task;
    }
}
