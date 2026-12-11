package com.flowpilot.flowpilot_backend.execution;

import com.flowpilot.flowpilot_backend.organization.OrganizationAccess;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@EnabledIfSystemProperty(named = "flowpilot.integration-tests", matches = "true")
@Transactional
class NotificationTenantIsolationTests {
    @Autowired private JdbcTemplate jdbc;
    @Autowired private JdbcClient client;
    @Autowired private OrganizationAccess access;

    @Test
    void isolatesNotificationEventsAndPreservesMultiOrganizationInboxes() {
        UUID recipient = UUID.randomUUID();
        jdbc.update("INSERT INTO users (id, email, password_hash, full_name) VALUES (?, ?, ?, ?)",
                recipient, recipient + "@example.test", "test-placeholder", "Notification Recipient");
        UUID first = insertOrganization(recipient);
        UUID second = insertOrganization(recipient);
        long firstNotice = insertNotice(first, recipient, insertEvent(first, recipient));
        long secondNotice = insertNotice(second, recipient, insertEvent(second, recipient));
        long inconsistentNotice = insertNotice(first, recipient, insertEvent(second, recipient));
        var notifications = new NotificationService(client, access);

        var inbox = notifications.list(first, recipient, false, 0, 1);
        assertThat(inbox.items()).extracting(NotificationService.Notice::id).containsExactly(firstNotice);
        assertThat(inbox.totalPages()).isEqualTo(1);
        assertThat(inbox.unreadCount()).isEqualTo(1);
        assertThat(notifications.list(second, recipient, true, 0, 10).items())
                .extracting(NotificationService.Notice::id).containsExactly(secondNotice);

        assertThatThrownBy(() -> notifications.setRead(first, recipient, inconsistentNotice, true))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        error -> assertThat(error.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
        notifications.setRead(first, recipient, firstNotice, true);
        assertThat(notifications.list(first, recipient, true, 0, 10).items()).isEmpty();
        assertThat(notifications.list(second, recipient, true, 0, 10).unreadCount()).isEqualTo(1);
        notifications.setRead(first, recipient, firstNotice, false);
        assertThat(notifications.list(first, recipient, true, 0, 10).unreadCount()).isEqualTo(1);
    }

    private UUID insertOrganization(UUID owner) {
        UUID org = UUID.randomUUID();
        UUID membership = UUID.randomUUID();
        jdbc.update("INSERT INTO organizations (id, name, slug) VALUES (?, 'Test Organization', ?)",
                org, "test-" + org);
        jdbc.update("""
                INSERT INTO organization_memberships (id, organization_id, user_id, status, joined_at, is_creator)
                VALUES (?, ?, ?, 'ACTIVE', CURRENT_TIMESTAMP, TRUE)
                """, membership, org, owner);
        jdbc.update("CALL seed_organization_roles(?)", org);
        jdbc.update("""
                INSERT INTO membership_roles (organization_id, membership_id, role_id)
                SELECT organization_id, ?, id FROM roles WHERE organization_id = ? AND code = 'OWNER'
                """, membership, org);
        return org;
    }

    private long insertEvent(UUID org, UUID actor) {
        UUID template = UUID.randomUUID();
        UUID version = UUID.randomUUID();
        UUID instance = UUID.randomUUID();
        jdbc.update("INSERT INTO workflow_templates (id, organization_id, name, created_by) VALUES (?, ?, ?, ?)",
                template, org, "Test Workflow", actor);
        jdbc.update("INSERT INTO workflow_template_versions (id, template_id, version_number) VALUES (?, ?, 1)",
                version, template);
        jdbc.update("""
                INSERT INTO workflow_instances (id, organization_id, template_id, template_version_id, started_by)
                VALUES (?, ?, ?, ?, ?)
                """, instance, org, template, version, actor);
        return jdbc.queryForObject("""
                INSERT INTO workflow_execution_events (organization_id, instance_id, actor_id, event_type)
                VALUES (?, ?, ?, 'WORKFLOW_STARTED') RETURNING id
                """, Long.class, org, instance, actor);
    }

    private long insertNotice(UUID org, UUID recipient, long event) {
        return jdbc.queryForObject("""
                INSERT INTO notifications (organization_id, recipient_id, event_id, kind)
                VALUES (?, ?, ?, 'WORKFLOW_STARTED') RETURNING id
                """, Long.class, org, recipient, event);
    }
}
