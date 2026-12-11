package com.flowpilot.flowpilot_backend.execution;

import com.flowpilot.flowpilot_backend.organization.OrganizationAccess;
import com.flowpilot.flowpilot_backend.web.RequiresCurrentAccount;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
@RequiresCurrentAccount
class WorkflowExecutionService {
    private static final TypeReference<List<ActiveToken>> ACTIVE_TOKENS = new TypeReference<>() {};
    private static final String INSTANCE_SELECT = """
            SELECT i.id, i.template_id, i.template_version_id, i.started_by, i.status, i.started_at, i.finished_at,
                   i.failure_reason, i.revision, v.version_number, v.definition_json ->> 'name' AS template_name, position.current_node_id, position.node_key, active.tokens
            FROM workflow_instances AS i
            JOIN workflow_template_versions AS v ON v.id = i.template_version_id
            LEFT JOIN LATERAL (
                SELECT jsonb_agg(jsonb_build_object('tokenId', token.id, 'nodeId', node.id, 'nodeKey', node.node_key,
                    'waitingAtJoin', node.node_type = 'PARALLEL_JOIN') ORDER BY node.node_key, token.id) AS tokens
                FROM execution_tokens AS token JOIN workflow_nodes AS node ON node.id = token.current_node_id
                WHERE token.instance_id = i.id AND token.finished_at IS NULL
                  AND NOT EXISTS (SELECT 1 FROM execution_tokens AS child WHERE child.instance_id = i.id
                    AND child.parent_token_id = token.id AND child.finished_at IS NULL)
            ) AS active ON TRUE
            LEFT JOIN LATERAL (
                SELECT node.id AS current_node_id, node.node_key
                FROM execution_tokens AS token JOIN workflow_nodes AS node ON node.id = token.current_node_id
                WHERE token.instance_id = i.id AND (
                    (i.status <> 'RUNNING' AND token.parent_token_id IS NULL)
                    OR (jsonb_array_length(active.tokens) = 1 AND token.id = (active.tokens -> 0 ->> 'tokenId')::uuid))
                ORDER BY token.created_at DESC, token.id LIMIT 1
            ) AS position ON TRUE
            """;
    private static final String TASK_SELECT = """
            SELECT t.id, t.instance_id, t.template_version_id, t.token_id, t.node_id, t.assignee_user_id,
                   t.assignee_team_id, t.status, t.created_at, t.due_at, t.completed_at,
                   t.approval_outcome, t.decision_comment,
                   COALESCE(t.status IN ('ASSIGNED', 'IN_PROGRESS') AND t.due_at <= CURRENT_TIMESTAMP, FALSE) AS overdue,
                   node.node_type, node.name, i.revision,
                   node.config_json ->> 'instructions' AS instructions,
                   node.config_json -> 'requireComment' = 'true'::jsonb AS requires_comment
            FROM tasks AS t JOIN workflow_nodes AS node ON node.id = t.node_id
            JOIN workflow_instances AS i ON i.id = t.instance_id
            """;
    private static final String TASK_VISIBILITY = """
            WHERE t.organization_id = :org AND (t.assignee_user_id = :account OR (
                t.assignee_user_id IS NULL AND EXISTS (SELECT 1 FROM team_members AS member
                    WHERE member.organization_id = t.organization_id AND member.team_id = t.assignee_team_id
                      AND member.user_id = :account)))
            """;
    private static final String INBOX_CANDIDATES = """
            SELECT t.id, t.created_at FROM tasks AS t
            WHERE t.organization_id = :org AND t.assignee_user_id = :account
            UNION ALL
            SELECT t.id, t.created_at FROM team_members AS member
            JOIN tasks AS t ON t.organization_id = member.organization_id AND t.assignee_team_id = member.team_id
            WHERE member.organization_id = :org AND member.user_id = :account AND t.assignee_user_id IS NULL
            """;

    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final OrganizationAccess access;
    private final WorkflowEngine engine;
    private final ExecutionEvents events;

    WorkflowExecutionService(JdbcClient jdbc, JsonMapper json, OrganizationAccess access,
                             WorkflowEngine engine, ExecutionEvents events) {
        this.jdbc = jdbc;
        this.json = json;
        this.access = access;
        this.engine = engine;
        this.events = events;
    }

    @Transactional
    public List<LaunchOption> launchOptions(UUID organizationId, UUID accountId) {
        requireAccess(organizationId, accountId);
        return jdbc.sql("""
                SELECT t.id, v.id AS version_id, v.version_number,
                       COALESCE(v.definition_json ->> 'name', t.name) AS name
                FROM workflow_templates AS t JOIN workflow_template_versions AS v ON v.template_id = t.id
                WHERE t.organization_id = :org AND t.status = 'PUBLISHED' AND v.status = 'PUBLISHED'
                ORDER BY lower(t.name), t.id, v.version_number DESC
                """).param("org", organizationId).query((row, index) -> new LaunchOption(
                        row.getObject("id", UUID.class), row.getObject("version_id", UUID.class),
                        row.getInt("version_number"), row.getString("name"))).list();
    }

    @Transactional
    public JsonNode definition(UUID organizationId, UUID accountId, UUID instanceId) {
        requireAccess(organizationId, accountId);
        String snapshot = jdbc.sql("""
                SELECT jsonb_build_object('name', v.definition_json ->> 'name', 'nodes', COALESCE((
                    SELECT jsonb_agg(jsonb_build_object('id', node ->> 'id', 'name', node ->> 'name'))
                    FROM jsonb_array_elements(v.definition_json -> 'nodes') AS node
                ), '[]'::jsonb))::text
                FROM workflow_instances AS i
                JOIN workflow_template_versions AS v ON v.id = i.template_version_id
                WHERE i.organization_id = :org AND i.id = :id
                """).param("org", organizationId).param("id", instanceId).query(String.class)
                .optional().orElseThrow(NotFound::new);
        return json.readTree(snapshot);
    }

    record LaunchOption(UUID templateId, UUID versionId, int versionNumber, String name) {
    }

    @Transactional
    public Instance launch(UUID organizationId, UUID accountId, UUID templateId, UUID versionId, Map<String, Object> input) {
        requireAccess(organizationId, accountId);
        String versionFilter = versionId == null ? "" : " AND v.id = :version";
        var lookup = jdbc.sql("""
                SELECT v.id FROM workflow_templates AS t
                JOIN workflow_template_versions AS v ON v.template_id = t.id
                WHERE t.organization_id = :org AND t.id = :template AND t.status = 'PUBLISHED' AND v.status = 'PUBLISHED'
                """ + versionFilter + " ORDER BY v.version_number DESC LIMIT 1")
                .param("org", organizationId).param("template", templateId);
        if (versionId != null) {
            lookup.param("version", versionId);
        }
        UUID publishedVersion = lookup.query(UUID.class).optional().orElseThrow(NotFound::new);
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO workflow_instances (id, organization_id, template_id, template_version_id, started_by, input_json)
                VALUES (:id, :org, :template, :version, :account, CAST(:input AS jsonb))
                """).param("id", id).param("org", organizationId).param("template", templateId)
                .param("version", publishedVersion).param("account", accountId).param("input", jsonObject(input)).update();
        events.append(organizationId, id, accountId, "WORKFLOW_STARTED", null, null);
        advanceSafely(organizationId, id, accountId, () -> engine.initialize(organizationId, id, publishedVersion, accountId));
        return findInstance(organizationId, id);
    }

    @Transactional
    public Instance getInstance(UUID organizationId, UUID accountId, UUID instanceId) {
        requireAccess(organizationId, accountId);
        return findInstance(organizationId, instanceId);
    }

    @Transactional
    public Page<Instance> listInstances(UUID organizationId, UUID accountId, int page, int size) {
        requireAccess(organizationId, accountId);
        var items = jdbc.sql(INSTANCE_SELECT + """
                WHERE i.organization_id = :org ORDER BY i.started_at DESC, i.id LIMIT :size OFFSET :offset
                """).param("org", organizationId).param("size", size).param("offset", (long) page * size)
                .query(this::readInstance).list();
        long total = jdbc.sql("SELECT count(*) FROM workflow_instances WHERE organization_id = :org")
                .param("org", organizationId).query(Long.class).single();
        return new Page<>(items, page, size, total, Math.ceilDiv(total, size));
    }

    @Transactional
    public Page<Deadline> deadlines(UUID organizationId, UUID accountId, DeadlineFilter filter, int page, int size) {
        if (!access.checkPermission(organizationId, accountId, "workflow:manage", false)) {
            throw new NotFound();
        }
        String scope = """
                FROM tasks AS t JOIN workflow_nodes AS node ON node.id = t.node_id
                JOIN workflow_instances AS instance ON instance.id = t.instance_id
                JOIN workflow_template_versions AS version ON version.id = t.template_version_id
                WHERE t.organization_id = :org AND t.status IN ('ASSIGNED', 'IN_PROGRESS') AND t.due_at IS NOT NULL
                """ + switch (filter) {
                    case OPEN -> "";
                    case OVERDUE -> " AND t.due_at <= CURRENT_TIMESTAMP";
                    case ESCALATED -> """
                             AND t.escalated_at IS NOT NULL AND EXISTS (
                                SELECT 1 FROM organization_memberships AS member
                                JOIN membership_roles AS grant_entry ON grant_entry.organization_id = member.organization_id
                                    AND grant_entry.membership_id = member.id
                                JOIN roles AS role ON role.id = grant_entry.role_id
                                WHERE member.organization_id = :org AND member.user_id = :account
                                  AND member.status = 'ACTIVE' AND role.code = t.escalation_role)
                            """;
                };
        var items = deadlineQuery("""
                SELECT t.id, t.instance_id, node.name, version.definition_json ->> 'name' AS workflow_name,
                       t.status, t.due_at, t.due_at <= CURRENT_TIMESTAMP AS overdue,
                       t.reminded_at, t.escalation_at, t.escalated_at, t.escalation_role
                """ + scope + " ORDER BY t.due_at, t.id LIMIT :size OFFSET :offset",
                organizationId, accountId, filter).param("size", size).param("offset", (long) page * size)
                .query((row, index) -> new Deadline(row.getObject("id", UUID.class), row.getObject("instance_id", UUID.class),
                        row.getString("name"), row.getString("workflow_name"), row.getString("status"),
                        row.getObject("due_at", OffsetDateTime.class), row.getBoolean("overdue"),
                        row.getObject("reminded_at", OffsetDateTime.class), row.getObject("escalation_at", OffsetDateTime.class),
                        row.getObject("escalated_at", OffsetDateTime.class), row.getString("escalation_role"))).list();
        long total = deadlineQuery("SELECT count(*) " + scope, organizationId, accountId, filter).query(Long.class).single();
        return new Page<>(items, page, size, total, Math.ceilDiv(total, size));
    }

    private JdbcClient.StatementSpec deadlineQuery(String sql, UUID org, UUID account, DeadlineFilter filter) {
        var query = jdbc.sql(sql).param("org", org);
        return filter == DeadlineFilter.ESCALATED ? query.param("account", account) : query;
    }

    enum DeadlineFilter { OPEN, OVERDUE, ESCALATED }

    record Deadline(UUID taskId, UUID instanceId, String taskName, String workflowName, String status,
                    OffsetDateTime dueAt, boolean overdue, OffsetDateTime remindedAt, OffsetDateTime escalationAt,
                    OffsetDateTime escalatedAt, String escalationRole) {
    }

    @Transactional
    public Page<Task> listTasks(UUID organizationId, UUID accountId, int page, int size) {
        requireAccess(organizationId, accountId);
        var items = visibleTasks("WITH visible AS (" + INBOX_CANDIDATES + """
                ORDER BY created_at DESC, id LIMIT :size OFFSET :offset)
                """ + TASK_SELECT + " JOIN visible ON visible.id = t.id ORDER BY t.created_at DESC, t.id",
                organizationId, accountId).param("size", size).param("offset", (long) page * size)
                .query((row, index) -> readTask(row).task()).list();
        long total = visibleTasks("SELECT count(*) FROM (" + INBOX_CANDIDATES + ") AS visible", organizationId, accountId)
                .query(Long.class).single();
        return new Page<>(items, page, size, total, Math.ceilDiv(total, size));
    }

    @Transactional
    public Task getTask(UUID organizationId, UUID accountId, UUID taskId) {
        requireAccess(organizationId, accountId);
        try {
            return findTask(organizationId, accountId, taskId).task();
        } catch (NotFound hidden) {
            try {
                requireManager(organizationId, accountId);
            } catch (org.springframework.security.access.AccessDeniedException denied) {
                throw hidden;
            }
            return findManagedTask(organizationId, taskId).task();
        }
    }

    @Transactional
    public Task reassign(UUID organizationId, UUID accountId, UUID taskId, UUID userId, UUID teamId) {
        if ((userId == null) == (teamId == null)) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.BAD_REQUEST, "Select exactly one user or team.");
        }
        requireManager(organizationId, accountId);
        var work = findManagedTask(organizationId, taskId);
        var task = work.task();
        if (!"ASSIGNED".equals(task.status()) && !"IN_PROGRESS".equals(task.status())) {
            throw new Conflict("Only open tasks can be reassigned.");
        }
        if (java.util.Objects.equals(userId, task.assigneeUserId())
                && java.util.Objects.equals(teamId, task.assigneeTeamId())) return task;

        var target = userId == null ? jdbc.sql("""
                SELECT id FROM teams WHERE organization_id = :org AND id = :target
                """) : jdbc.sql("""
                SELECT account.id FROM organization_memberships AS member JOIN users AS account ON account.id = member.user_id
                WHERE member.organization_id = :org AND account.id = :target
                  AND member.status = 'ACTIVE' AND account.status = 'ACTIVE'
                FOR SHARE OF account, member
                """);
        target.param("org", organizationId).param("target", userId == null ? teamId : userId)
                .query(UUID.class).optional().orElseThrow(NotFound::new);
        reserveRevision(organizationId, task.instanceId(), work.revision());
        requireActiveWork(work);
        jdbc.sql("""
                UPDATE tasks SET assignee_user_id = :user, assignee_team_id = :team,
                    status = CASE WHEN CAST(:user AS uuid) IS NULL THEN 'ASSIGNED' ELSE status END
                WHERE organization_id = :org AND id = :id
                """).param("user", userId).param("team", teamId).param("org", organizationId).param("id", taskId).update();
        jdbc.sql("""
                INSERT INTO task_assignment_history
                    (organization_id, task_id, actor_id, kind, previous_user_id, previous_team_id, user_id, team_id)
                VALUES (:org, :task, :actor, 'REASSIGNED', :previousUser, :previousTeam, :user, :team)
                """).param("org", organizationId).param("task", taskId).param("actor", accountId)
                .param("previousUser", task.assigneeUserId()).param("previousTeam", task.assigneeTeamId())
                .param("user", userId).param("team", teamId).update();
        events.append(organizationId, task.instanceId(), accountId, "TASK_REASSIGNED", task.nodeId(), taskId);
        return findManagedTask(organizationId, taskId).task();
    }

    private void requireManager(UUID org, UUID account) {
        if (!access.checkPermission(org, account, "workflow:manage", false)) throw new NotFound();
    }

    private Work findManagedTask(UUID org, UUID id) {
        return jdbc.sql(TASK_SELECT + " WHERE t.organization_id = :org AND t.id = :id")
                .param("org", org).param("id", id).query((row, index) -> readTask(row)).optional().orElseThrow(NotFound::new);
    }

    @Transactional
    public Task claimTask(UUID organizationId, UUID accountId, UUID taskId) {
        requireAccess(organizationId, accountId);
        var work = findTask(organizationId, accountId, taskId);
        var task = work.task();
        if (!"ASSIGNED".equals(task.status()) || task.assigneeUserId() != null || task.assigneeTeamId() == null) {
            throw new Conflict("Only unclaimed team tasks can be claimed.");
        }
        reserveRevision(organizationId, task.instanceId(), work.revision());
        requireActiveWork(work);
        jdbc.sql("UPDATE tasks SET assignee_user_id = :account WHERE organization_id = :org AND id = :id")
                .param("account", accountId).param("org", organizationId).param("id", taskId).update();
        events.append(organizationId, task.instanceId(), accountId, "TASK_CLAIMED", task.nodeId(), taskId);
        return findTask(organizationId, accountId, taskId).task();
    }

    @Transactional
    public Task startTask(UUID organizationId, UUID accountId, UUID taskId) {
        requireAccess(organizationId, accountId);
        var work = findTask(organizationId, accountId, taskId);
        var task = work.task();
        requireAssignee(task, accountId);
        if (!"ASSIGNED".equals(task.status())) {
            throw new Conflict("Only an assigned task can be started.");
        }
        reserveRevision(organizationId, task.instanceId(), work.revision());
        requireActiveWork(work);
        jdbc.sql("UPDATE tasks SET status = 'IN_PROGRESS' WHERE organization_id = :org AND id = :id")
                .param("org", organizationId).param("id", taskId).update();
        events.append(organizationId, task.instanceId(), accountId, "TASK_STARTED", task.nodeId(), taskId);
        return findTask(organizationId, accountId, taskId).task();
    }

    @Transactional
    public Task completeTask(UUID organizationId, UUID accountId, UUID taskId, Map<String, Object> output) {
        requireAccess(organizationId, accountId);
        var work = findTask(organizationId, accountId, taskId);
        if (!"TASK".equals(work.task().nodeType())) {
            throw new Conflict("Approval tasks must be approved or rejected.");
        }
        finish(organizationId, accountId, work, output, null, null);
        return findTask(organizationId, accountId, taskId).task();
    }

    @Transactional
    public Task decideTask(UUID organizationId, UUID accountId, UUID taskId, ApprovalOutcome outcome, String comment) {
        requireAccess(organizationId, accountId);
        var work = findTask(organizationId, accountId, taskId);
        if (!"APPROVAL".equals(work.task().nodeType())) {
            throw new Conflict("Only approval tasks can be approved or rejected.");
        }
        String note = comment == null ? null : comment.strip();
        if (work.task().requiresComment() && (note == null || note.isEmpty())) {
            throw new InvalidDecision("A comment is required for this approval.");
        }
        finish(organizationId, accountId, work, Map.of("outcome", outcome.name()), outcome.name(), note);
        return findTask(organizationId, accountId, taskId).task();
    }

    private void finish(UUID organizationId, UUID accountId, Work work, Map<String, Object> output,
                        String outcome, String comment) {
        var task = work.task();
        requireAssignee(task, accountId);
        if ("COMPLETED".equals(task.status())) {
            throw new Conflict("This task is already complete.");
        }
        reserveRevision(organizationId, task.instanceId(), work.revision());
        requireActiveWork(work);
        int updated = jdbc.sql("""
                UPDATE tasks SET status = 'COMPLETED', completed_at = CURRENT_TIMESTAMP, output_json = CAST(:output AS jsonb),
                    approval_outcome = :outcome, decision_comment = :comment
                WHERE organization_id = :org AND id = :id AND status IN ('ASSIGNED', 'IN_PROGRESS')
                """).param("org", organizationId).param("id", task.id()).param("output", jsonObject(output))
                .param("outcome", outcome).param("comment", comment).update();
        if (updated != 1) {
            throw new Conflict("This task is already complete or closed.");
        }
        events.append(organizationId, task.instanceId(), accountId,
                outcome == null ? "TASK_COMPLETED" : "TASK_" + outcome, task.nodeId(), task.id());
        advanceSafely(organizationId, task.instanceId(), accountId,
                () -> engine.advance(organizationId, task.instanceId(), work.versionId(), work.tokenId(),
                        task.nodeId(), outcome, accountId));
    }

    @Transactional
    public Instance cancel(UUID organizationId, UUID accountId, UUID instanceId) {
        requireAccess(organizationId, accountId);
        var instance = requireCancellationAccess(organizationId, accountId, instanceId);
        reserveRevision(organizationId, instanceId, instance.revision());
        stop(organizationId, instanceId, accountId, "CANCELLED", null);
        return findInstance(organizationId, instanceId);
    }

    Instance requireCancellationAccess(UUID organizationId, UUID accountId, UUID instanceId) {
        var instance = findInstance(organizationId, instanceId);
        if (!instance.startedBy().equals(accountId)
                && !access.checkPermission(organizationId, accountId, "workflow:manage", false)) {
            throw new NotFound();
        }
        return instance;
    }

    void requireTaskReplayAccess(UUID organizationId, UUID accountId, UUID taskId) {
        var task = findTask(organizationId, accountId, taskId).task();
        if (!accountId.equals(task.assigneeUserId())) {
            throw new NotFound();
        }
    }

    @Transactional
    public Page<ExecutionEvents.Event> history(UUID organizationId, UUID accountId, UUID instanceId, int page, int size) {
        requireAccess(organizationId, accountId);
        findInstance(organizationId, instanceId);
        return events.history(organizationId, instanceId, page, size);
    }

    private void reserveRevision(UUID org, UUID instance, long revision) {
        int changed = jdbc.sql("""
                UPDATE workflow_instances SET revision = revision + 1
                WHERE organization_id = :org AND id = :instance AND revision = :revision AND status = 'RUNNING'
                """).param("org", org).param("instance", instance).param("revision", revision).update();
        if (changed != 1) {
            throw new Conflict("The workflow changed or is no longer running. Refresh its state and try again.");
        }
    }

    private void advanceSafely(UUID org, UUID instance, UUID actor, Runnable advance) {
        try {
            advance.run();
        } catch (EngineFailure failure) {
            stop(org, instance, actor, "FAILED", failure.getMessage());
        }
    }

    private void stop(UUID org, UUID instance, UUID actor, String status, String reason) {
        var cancelledTasks = jdbc.sql("""
                UPDATE tasks SET status = 'CANCELLED'
                WHERE organization_id = :org AND instance_id = :instance AND status IN ('ASSIGNED', 'IN_PROGRESS')
                RETURNING id, node_id
                """).param("org", org).param("instance", instance).query((row, index) -> new ClosedTask(
                        row.getObject("id", UUID.class), row.getObject("node_id", UUID.class))).list();
        for (var task : cancelledTasks) {
            events.append(org, instance, actor, "TASK_CANCELLED", task.nodeId(), task.id());
        }
        jdbc.sql("""
                UPDATE execution_tokens SET finished_at = CURRENT_TIMESTAMP
                WHERE organization_id = :org AND instance_id = :instance AND finished_at IS NULL
                """).param("org", org).param("instance", instance).update();
        jdbc.sql("""
                UPDATE workflow_instances SET status = :status, failure_reason = :reason, finished_at = CURRENT_TIMESTAMP
                WHERE organization_id = :org AND id = :instance
                """).param("org", org).param("instance", instance).param("status", status).param("reason", reason).update();
        events.append(org, instance, actor, "WORKFLOW_" + status, null, null);
    }

    private void requireActiveWork(Work work) {
        boolean active = jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM execution_tokens AS token JOIN workflow_instances AS instance
                    ON instance.id = token.instance_id WHERE token.id = :token AND instance.id = :instance
                    AND token.current_node_id = :node AND token.finished_at IS NULL AND instance.status = 'RUNNING')
                """).param("token", work.tokenId()).param("instance", work.task().instanceId())
                .param("node", work.task().nodeId()).query(Boolean.class).single();
        if (!active) {
            throw new Conflict("This task is no longer the active step of a running workflow.");
        }
    }

    private String jsonObject(Map<String, Object> value) {
        return json.writeValueAsString(value == null ? Map.of() : value);
    }

    void requireAccess(UUID organizationId, UUID accountId) {
        if (!access.checkPermission(organizationId, accountId, "workflow:run", false)) {
            throw new NotFound();
        }
    }

    private void requireAssignee(Task task, UUID accountId) {
        if (!accountId.equals(task.assigneeUserId())) {
            throw new Conflict("Claim this team task before starting or completing it.");
        }
    }

    private Instance findInstance(UUID organizationId, UUID instanceId) {
        return jdbc.sql(INSTANCE_SELECT + " WHERE i.organization_id = :org AND i.id = :id")
                .param("org", organizationId).param("id", instanceId).query(this::readInstance)
                .optional().orElseThrow(NotFound::new);
    }

    private Work findTask(UUID organizationId, UUID accountId, UUID taskId) {
        return visibleTasks(TASK_SELECT + TASK_VISIBILITY + " AND t.id = :id", organizationId, accountId)
                .param("id", taskId).query((row, index) -> readTask(row)).optional().orElseThrow(NotFound::new);
    }

    private JdbcClient.StatementSpec visibleTasks(String sql, UUID organizationId, UUID accountId) {
        return jdbc.sql(sql).param("org", organizationId).param("account", accountId);
    }

    private Instance readInstance(ResultSet row, int index) throws SQLException {
        String tokens = row.getString("tokens");
        return new Instance(row.getObject("id", UUID.class), row.getObject("template_id", UUID.class),
                row.getObject("template_version_id", UUID.class), row.getObject("started_by", UUID.class),
                row.getString("status"), row.getObject("current_node_id", UUID.class), row.getString("node_key"),
                row.getObject("started_at", OffsetDateTime.class), row.getObject("finished_at", OffsetDateTime.class),
                row.getLong("revision"), row.getString("failure_reason"),
                tokens == null ? List.of() : json.readValue(tokens, ACTIVE_TOKENS),
                row.getString("template_name"), row.getInt("version_number"));
    }

    private static Work readTask(ResultSet row) throws SQLException {
        var task = new Task(row.getObject("id", UUID.class), row.getObject("instance_id", UUID.class),
                row.getObject("node_id", UUID.class), row.getString("name"), row.getString("instructions"),
                row.getString("status"), row.getObject("assignee_user_id", UUID.class),
                row.getObject("assignee_team_id", UUID.class), row.getObject("created_at", OffsetDateTime.class),
                row.getObject("due_at", OffsetDateTime.class), row.getObject("completed_at", OffsetDateTime.class),
                row.getString("node_type"), row.getBoolean("requires_comment"), row.getString("approval_outcome"),
                row.getString("decision_comment"), row.getBoolean("overdue"));
        return new Work(task, row.getObject("template_version_id", UUID.class), row.getObject("token_id", UUID.class),
                row.getLong("revision"));
    }

    record Instance(UUID id, UUID templateId, UUID templateVersionId, UUID startedBy, String status,
                    UUID currentNodeId, String currentNodeKey, OffsetDateTime startedAt, OffsetDateTime finishedAt,
                    long revision, String failureReason, List<ActiveToken> activeTokens, String templateName, int versionNumber) {
        Instance {
            activeTokens = activeTokens == null ? List.of() : List.copyOf(activeTokens);
        }
    }

    record ActiveToken(UUID tokenId, UUID nodeId, String nodeKey, boolean waitingAtJoin) {
    }

    record Task(UUID id, UUID instanceId, UUID nodeId, String name, String instructions, String status,
                UUID assigneeUserId, UUID assigneeTeamId, OffsetDateTime createdAt, OffsetDateTime dueAt,
                OffsetDateTime completedAt, String nodeType, boolean requiresComment, String approvalOutcome,
                String decisionComment, boolean overdue) {
    }

    record Page<T>(List<T> items, int page, int size, long totalElements, long totalPages) {
    }

    private record ClosedTask(UUID id, UUID nodeId) {
    }

    private record Work(Task task, UUID versionId, UUID tokenId, long revision) {
    }

    static class NotFound extends RuntimeException {
    }

    static class Conflict extends RuntimeException {
        Conflict(String message) {
            super(message);
        }
    }

    static class EngineFailure extends Conflict {
        EngineFailure(String message) {
            super(message);
        }
    }

    enum ApprovalOutcome { APPROVED, REJECTED }

    static class InvalidDecision extends RuntimeException {
        InvalidDecision(String message) {
            super(message);
        }
    }
}
