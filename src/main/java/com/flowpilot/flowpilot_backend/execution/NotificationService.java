package com.flowpilot.flowpilot_backend.execution;

import com.flowpilot.flowpilot_backend.organization.OrganizationAccess;
import com.flowpilot.flowpilot_backend.web.RequiresCurrentAccount;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

@Service
@RequiresCurrentAccount
class NotificationService {
    private static final String EVENT_JOIN = """
            FROM notifications AS n
            JOIN workflow_execution_events AS event ON event.id = n.event_id AND event.organization_id = n.organization_id
            """;
    private static final String INBOX = " WHERE n.organization_id = :org AND n.recipient_id = :account";
    private final JdbcClient jdbc;
    private final OrganizationAccess access;

    NotificationService(JdbcClient jdbc, OrganizationAccess access) {
        this.jdbc = jdbc;
        this.access = access;
    }

    @Transactional
    public Inbox list(UUID org, UUID accountId, boolean unreadOnly, int page, int size) {
        authorize(org, accountId);
        String filter = INBOX + (unreadOnly ? " AND n.read_at IS NULL" : "");
        var items = scoped("""
                SELECT n.id, n.kind, n.created_at, n.read_at, event.instance_id, task.id AS task_id, node.name
                """ + EVENT_JOIN + """
                JOIN workflow_instances AS instance ON instance.id = event.instance_id
                    AND instance.organization_id = event.organization_id
                LEFT JOIN tasks AS task ON task.id = event.task_id AND task.instance_id = instance.id
                    AND task.organization_id = instance.organization_id
                LEFT JOIN workflow_nodes AS node ON node.id = event.node_id
                    AND node.template_version_id = instance.template_version_id
                """ + filter + " ORDER BY n.id DESC LIMIT :size OFFSET :offset", org, accountId)
                .param("size", size).param("offset", (long) page * size)
                .query((row, index) -> new Notice(row.getLong("id"), row.getString("kind"),
                        row.getObject("created_at", OffsetDateTime.class), row.getObject("read_at", OffsetDateTime.class),
                        row.getObject("instance_id", UUID.class), row.getObject("task_id", UUID.class),
                        row.getString("name"))).list();
        long total = scoped("SELECT count(*) " + EVENT_JOIN + filter, org, accountId).query(Long.class).single();
        long unread = unreadOnly ? total : scoped("SELECT count(*) " + EVENT_JOIN + INBOX + " AND n.read_at IS NULL",
                org, accountId).query(Long.class).single();
        return new Inbox(items, page, Math.ceilDiv(total, size), unread);
    }

    @Transactional
    public void setRead(UUID org, UUID accountId, long id, boolean read) {
        authorize(org, accountId);
        int changed = scoped("""
                UPDATE notifications AS n SET read_at = CASE WHEN :read THEN COALESCE(read_at, CURRENT_TIMESTAMP) ELSE NULL END
                FROM workflow_execution_events AS event
                """ + INBOX + """
                 AND n.id = :id AND event.id = n.event_id AND event.organization_id = n.organization_id
                """, org, accountId).param("read", read).param("id", id).update();
        if (changed == 0) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
    }

    private void authorize(UUID org, UUID accountId) {
        if (!access.checkPermission(org, accountId, "organization:read", false)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
    }

    private JdbcClient.StatementSpec scoped(String sql, UUID org, UUID accountId) {
        return jdbc.sql(sql).param("org", org).param("account", accountId);
    }

    record Inbox(List<Notice> items, int page, long totalPages, long unreadCount) {
    }

    record Notice(long id, String kind, OffsetDateTime createdAt, OffsetDateTime readAt,
                  UUID instanceId, UUID taskId, String taskName) {
    }
}

