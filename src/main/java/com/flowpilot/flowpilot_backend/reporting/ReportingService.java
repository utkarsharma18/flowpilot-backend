package com.flowpilot.flowpilot_backend.reporting;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.flowpilot.flowpilot_backend.organization.OrganizationAccess;
import com.flowpilot.flowpilot_backend.web.RequiresCurrentAccount;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

@Service
@RequiresCurrentAccount
class ReportingService {
    private static final String RUN_WINDOW = """
            WHERE i.organization_id = :org AND i.started_at >= :from AND i.started_at < COALESCE(CAST(:to AS timestamptz), statement_timestamp())
                AND (CAST(:template AS uuid) IS NULL OR i.template_id = :template)
            """;
    private static final String TASK_WINDOW = """
            FROM tasks AS t JOIN workflow_instances AS i ON i.id = t.instance_id AND i.organization_id = t.organization_id
            WHERE t.organization_id = :org AND t.created_at >= :from AND t.created_at < COALESCE(CAST(:to AS timestamptz), statement_timestamp())
                AND (CAST(:template AS uuid) IS NULL OR i.template_id = :template)
            """;
    private static final String AUDIT = """
            WITH activity AS (
                SELECT 'organization' AS source, id, actor_id, event_type, resource_type, resource_id,
                    NULL::uuid AS instance_id, occurred_at
                FROM organization_audit_events WHERE organization_id = :org
                UNION ALL
                SELECT 'execution', id, actor_id, event_type,
                    CASE WHEN task_id IS NULL THEN 'WORKFLOW_INSTANCE' ELSE 'TASK' END,
                    COALESCE(task_id, instance_id), instance_id, occurred_at
                FROM workflow_execution_events WHERE organization_id = :org
            )
            """;
    private static final String AUDIT_FILTER = """
            FROM activity AS a
            WHERE a.occurred_at >= :from AND a.occurred_at < COALESCE(CAST(:to AS timestamptz), statement_timestamp())
              AND (CAST(:actor AS uuid) IS NULL OR a.actor_id = :actor)
              AND (CAST(:resource AS uuid) IS NULL OR a.resource_id = :resource OR a.instance_id = :resource)
              AND (strpos(lower(replace(a.event_type, '_', ' ')), :search) > 0
                OR strpos(lower(a.event_type), :search) > 0
                OR a.actor_id IN (SELECT id FROM users WHERE strpos(lower(full_name), :search) > 0)
                OR (a.actor_id IS NULL AND strpos('system', :search) > 0)
                OR strpos(lower(a.resource_type), :search) > 0)
            """;

    private final JdbcClient jdbc;
    private final OrganizationAccess access;

    ReportingService(JdbcClient jdbc, OrganizationAccess access) {
        this.jdbc = jdbc;
        this.access = access;
    }

    @Transactional
    public Overview overview(UUID org, UUID accountId, Window window, UUID template) {
        authorize(org, accountId);
        var runs = window("""
                SELECT count(*) FILTER (WHERE i.status = 'COMPLETED') AS completed,
                       count(*) FILTER (WHERE i.status = 'REJECTED') AS rejected,
                       count(*) FILTER (WHERE i.status = 'RUNNING') AS running,
                       count(*) FILTER (WHERE i.status = 'FAILED') AS failed,
                       count(*) FILTER (WHERE i.status = 'CANCELLED') AS cancelled,
                       (avg(EXTRACT(EPOCH FROM i.finished_at - i.started_at))
                           FILTER (WHERE i.status = 'COMPLETED'))::double precision AS seconds
                FROM workflow_instances AS i
                """ + RUN_WINDOW, org, window, template).query((row, index) -> new RunMetrics(
                        row.getLong("completed"), row.getLong("rejected"), row.getLong("running"),
                        row.getLong("failed"), row.getLong("cancelled"), row.getObject("seconds", Double.class))).single();
        var tasks = window("""
                SELECT count(*) FILTER (WHERE t.status = 'COMPLETED') AS completed,
                       avg(EXTRACT(EPOCH FROM t.completed_at - t.created_at))::double precision AS seconds,
                       count(*) FILTER (WHERE t.status = 'COMPLETED' AND t.due_at IS NOT NULL) AS measured,
                       count(*) FILTER (WHERE t.status = 'COMPLETED' AND t.completed_at <= t.due_at) AS on_time,
                       count(*) FILTER (WHERE t.status IN ('ASSIGNED', 'IN_PROGRESS') AND t.due_at IS NOT NULL) AS open_due,
                       count(*) FILTER (WHERE t.status IN ('ASSIGNED', 'IN_PROGRESS') AND t.due_at <= CURRENT_TIMESTAMP) AS overdue
                """ + TASK_WINDOW, org, window, template).query((row, index) -> new TaskMetrics(
                        row.getLong("completed"), row.getObject("seconds", Double.class), row.getLong("measured"),
                        row.getLong("on_time"), row.getLong("open_due"), row.getLong("overdue"))).single();
        return new Overview(runs, tasks);
    }

    @Transactional
    public List<Bottleneck> bottlenecks(UUID org, UUID accountId, Window window, UUID template) {
        authorize(org, accountId);
        return window("""
                SELECT i.template_id, t.template_version_id, t.node_id, node.name,
                       count(*) AS sample_count, avg(EXTRACT(EPOCH FROM t.completed_at - t.created_at)) AS seconds,
                       count(*) FILTER (WHERE t.completed_at > t.due_at) AS late,
                       count(t.due_at) AS with_deadline
                """ + TASK_WINDOW.replace("WHERE t.organization_id", "JOIN workflow_nodes AS node ON node.id = t.node_id WHERE t.organization_id")
                + """
                 AND t.status = 'COMPLETED'
                GROUP BY i.template_id, t.template_version_id, t.node_id, node.name
                HAVING count(*) >= 3
                ORDER BY seconds DESC, t.node_id LIMIT 20
                """, org, window, template).query((row, index) -> new Bottleneck(
                        row.getObject("template_id", UUID.class), row.getObject("template_version_id", UUID.class),
                        row.getObject("node_id", UUID.class), row.getString("name"), row.getLong("sample_count"),
                        row.getDouble("seconds"), row.getLong("late"), row.getLong("with_deadline"))).list();
    }

    @Transactional
    public Page<SlowTask> samples(UUID org, UUID accountId, Window window, UUID template, UUID nodeId, int page, int size) {
        authorize(org, accountId);
        String filter = TASK_WINDOW + " AND t.node_id = :node AND t.status = 'COMPLETED'";
        var items = window("""
                SELECT t.id, t.instance_id, t.completed_at, EXTRACT(EPOCH FROM t.completed_at - t.created_at) AS seconds
                """ + filter + " ORDER BY seconds DESC, t.id LIMIT :size OFFSET :offset", org, window, template)
                .param("node", nodeId).param("size", size).param("offset", (long) page * size)
                .query((row, index) -> new SlowTask(row.getObject("id", UUID.class),
                        row.getObject("instance_id", UUID.class), row.getObject("completed_at", OffsetDateTime.class),
                        row.getDouble("seconds"))).list();
        long total = window("SELECT count(*) " + filter, org, window, template).param("node", nodeId)
                .query(Long.class).single();
        return new Page<>(items, page, Math.ceilDiv(total, size));
    }

    @Transactional
    public Page<Workload> assignees(UUID org, UUID accountId, Window window, UUID template, int page, int size) {
        authorize(org, accountId);
        String grouped = """
                SELECT COALESCE(t.assignee_user_id, t.assignee_team_id) AS assignee_id,
                       CASE WHEN t.assignee_user_id IS NOT NULL THEN 'USER' ELSE 'TEAM' END AS kind,
                       COALESCE(u.full_name, team.name, 'Unknown assignee') AS name,
                       count(*) AS task_count, count(*) FILTER (WHERE t.due_at <= CURRENT_TIMESTAMP) AS overdue,
                       avg(EXTRACT(EPOCH FROM CURRENT_TIMESTAMP - t.created_at)) AS age_seconds
                """ + TASK_WINDOW.replace("WHERE t.organization_id", """
                LEFT JOIN users AS u ON u.id = t.assignee_user_id
                LEFT JOIN teams AS team ON team.id = t.assignee_team_id AND team.organization_id = t.organization_id
                WHERE t.organization_id""") + """
                 AND t.status IN ('ASSIGNED', 'IN_PROGRESS')
                GROUP BY COALESCE(t.assignee_user_id, t.assignee_team_id),
                         t.assignee_user_id IS NOT NULL, u.full_name, team.name
                """;
        var items = window(grouped + " ORDER BY task_count DESC, kind, assignee_id LIMIT :size OFFSET :offset", org, window, template)
                .param("size", size).param("offset", (long) page * size)
                .query((row, index) -> new Workload(row.getObject("assignee_id", UUID.class), row.getString("kind"),
                        row.getString("name"), row.getLong("task_count"), row.getLong("overdue"),
                        row.getDouble("age_seconds"))).list();
        long total = window("SELECT count(*) FROM (" + grouped + ") AS buckets", org, window, template)
                .query(Long.class).single();
        return new Page<>(items, page, Math.ceilDiv(total, size));
    }

    @Transactional
    public Page<AuditEvent> audit(UUID org, UUID accountId, Window window, String search, UUID actor, UUID resource,
                                 int page, int size) {
        authorize(org, accountId);
        var items = auditQuery(AUDIT + ", matching AS (SELECT a.* " + AUDIT_FILTER + """
                ORDER BY occurred_at DESC, source, id DESC LIMIT :size OFFSET :offset
                )
                SELECT a.*, COALESCE(u.full_name, 'System') AS actor_name
                FROM matching AS a LEFT JOIN users AS u ON u.id = a.actor_id
                ORDER BY occurred_at DESC, source, id DESC
                """,
                org, window, search, actor, resource).param("size", size).param("offset", (long) page * size)
                .query((row, index) -> new AuditEvent(row.getString("source"), row.getLong("id"),
                        row.getObject("actor_id", UUID.class), row.getString("actor_name"), row.getString("event_type"),
                        row.getString("resource_type"), row.getObject("resource_id", UUID.class),
                        row.getObject("instance_id", UUID.class), row.getObject("occurred_at", OffsetDateTime.class))).list();
        long total = auditQuery(AUDIT + "SELECT count(*) " + AUDIT_FILTER, org, window, search, actor, resource)
                .query(Long.class).single();
        return new Page<>(items, page, Math.ceilDiv(total, size));
    }

    private JdbcClient.StatementSpec auditQuery(String sql, UUID org, Window window, String search, UUID actor, UUID resource) {
        return jdbc.sql(sql).param("org", org).param("from", window.from()).param("to", window.to())
                .param("search", search.strip().toLowerCase(java.util.Locale.ROOT)).param("actor", actor).param("resource", resource);
    }

    private JdbcClient.StatementSpec window(String sql, UUID org, Window window, UUID template) {
        return jdbc.sql(sql).param("org", org).param("from", window.from()).param("to", window.to()).param("template", template);
    }

    private void authorize(UUID org, UUID accountId) {
        if (!access.checkPermission(org, accountId, "workflow:manage", false)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
    }

    record Window(OffsetDateTime from, OffsetDateTime to) {}
    record RunMetrics(long completed, long rejected, long running, long failed, long cancelled, Double averageCompletionSeconds) {
        @JsonProperty
        public Double successRate() { return rate(completed, completed + rejected + failed + cancelled); }
        @JsonProperty
        public Double rejectionRate() { return rate(rejected, completed + rejected + failed + cancelled); }
    }
    record TaskMetrics(long completed, Double averageCompletionSeconds, long completedWithDeadline,
                       long completedOnTime, long openWithDeadline, long overdue) {
        @JsonProperty
        public Double slaCompliance() { return rate(completedOnTime, completedWithDeadline); }
        @JsonProperty
        public Double overdueRate() { return rate(overdue, openWithDeadline); }
    }
    private static Double rate(long numerator, long denominator) {
        return denominator == 0 ? null : (double) numerator / denominator;
    }
    record Overview(RunMetrics runs, TaskMetrics tasks) {}
    record Bottleneck(UUID templateId, UUID versionId, UUID nodeId, String name, long sampleCount,
                      double averageSeconds, long late, long withDeadline) {}
    record SlowTask(UUID taskId, UUID instanceId, OffsetDateTime completedAt, double seconds) {}
    record Workload(UUID assigneeId, String kind, String name, long openTasks, long overdue, double averageAgeSeconds) {}
    record AuditEvent(String source, long id, UUID actorId, String actorName, String eventType, String resourceType,
                      UUID resourceId, UUID instanceId, OffsetDateTime occurredAt) {}
    record Page<T>(List<T> items, int page, long totalPages) {}
}

