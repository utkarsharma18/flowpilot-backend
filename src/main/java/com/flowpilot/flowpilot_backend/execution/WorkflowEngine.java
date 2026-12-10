package com.flowpilot.flowpilot_backend.execution;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;

@Component
class WorkflowEngine {
    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final WorkflowConditionEvaluator evaluator;
    private final ExecutionEvents events;

    WorkflowEngine(JdbcClient jdbc, JsonMapper json, WorkflowConditionEvaluator evaluator, ExecutionEvents events) {
        this.jdbc = jdbc;
        this.json = json;
        this.evaluator = evaluator;
        this.events = events;
    }

    void initialize(UUID organizationId, UUID instanceId, UUID versionId, UUID actor) {
        var starts = jdbc.sql("""
                SELECT id FROM workflow_nodes WHERE template_version_id = :version AND node_type = 'START'
                """).param("version", versionId).query(UUID.class).list();
        if (starts.size() != 1) {
            throw new WorkflowExecutionService.EngineFailure("The published workflow requires exactly one START node.");
        }
        UUID start = starts.getFirst();
        var run = new Run(organizationId, instanceId, versionId, actor);
        UUID token = createToken(run, start, null);
        events.append(organizationId, instanceId, actor, "NODE_ENTERED", start, null);
        advance(organizationId, instanceId, versionId, token, start, null, actor);
    }

    void advance(UUID organizationId, UUID instanceId, UUID versionId, UUID tokenId, UUID currentNode, String outcome, UUID actor) {
        var run = new Run(organizationId, instanceId, versionId, actor);
        var pending = new ArrayDeque<Branch>();
        follow(run, tokenId, currentNode, outcome, null, pending);
        while (!pending.isEmpty()) {
            var branch = pending.removeFirst();
            follow(run, branch.token(), branch.split(), null, branch.destination(), pending);
        }
    }

    private void follow(Run run, UUID token, UUID current, String outcome, Destination first, ArrayDeque<Branch> pending) {
        var visited = new HashSet<UUID>();
        visited.add(current);
        Destination next = first;
        while (true) {
            if (next == null) {
                var matches = destinations(run.version(), current, outcome);
                if (matches.size() != 1) {
                    throw new WorkflowExecutionService.EngineFailure("The current workflow result must match exactly one transition.");
                }
                next = matches.getFirst();
            }
            if (!visited.add(next.id())) {
                throw new WorkflowExecutionService.EngineFailure("An automatic transition revisited a workflow node.");
            }
            moveToken(run.instance(), token, current, next);
            events.append(run.org(), run.instance(), run.actor(), "NODE_ENTERED", next.id(), null);
            outcome = null;
            switch (next.type()) {
                case "TASK", "APPROVAL" -> {
                    UUID task = createTask(run.org(), run.instance(), run.version(), token, next);
                    events.append(run.org(), run.instance(), run.actor(), "TASK_ASSIGNED", next.id(), task);
                    return;
                }
                case "END" -> {
                    finish(run, next);
                    return;
                }
                case "DECISION" -> outcome = decisionOutcome(run, next);
                case "PARALLEL_SPLIT" -> {
                    fork(run, token, next, pending);
                    return;
                }
                case "PARALLEL_JOIN" -> {
                    var parent = join(run, token, next);
                    if (parent == null) {
                        return;
                    }
                    token = parent.token();
                }
                default -> throw new WorkflowExecutionService.EngineFailure("The next workflow node is invalid.");
            }
            current = next.id();
            next = null;
        }
    }

    private void finish(Run run, Destination end) {
        String status = end.outcome() == null ? "COMPLETED" : end.outcome();
        int finished = jdbc.sql("""
                UPDATE workflow_instances SET status = :status, finished_at = CURRENT_TIMESTAMP WHERE id = :id
                  AND NOT EXISTS (SELECT 1 FROM execution_tokens WHERE instance_id = :id AND finished_at IS NULL)
                """).param("status", status).param("id", run.instance()).update();
        if (finished != 1) {
            throw new WorkflowExecutionService.EngineFailure("A branch reached END before its parallel join.");
        }
        events.append(run.org(), run.instance(), run.actor(), "WORKFLOW_" + status, end.id(), null);
    }

    private void fork(Run run, UUID parent, Destination split, ArrayDeque<Branch> pending) {
        var branches = destinations(run.version(), split.id(), null);
        if (branches.size() < 2) {
            throw new WorkflowExecutionService.EngineFailure("A parallel split requires at least two branches.");
        }
        events.append(run.org(), run.instance(), run.actor(), "PARALLEL_SPLIT", split.id(), null);
        // Persist every sibling before any can reach the join.
        for (var destination : branches) {
            pending.addLast(new Branch(createToken(run, split.id(), parent), split.id(), destination));
        }
    }

    private Parent join(Run run, UUID token, Destination join) {
        var parent = jdbc.sql("""
                SELECT parent.id, parent.current_node_id FROM execution_tokens AS child
                JOIN execution_tokens AS parent ON parent.instance_id = child.instance_id AND parent.id = child.parent_token_id
                JOIN workflow_nodes AS split ON split.id = parent.current_node_id
                JOIN workflow_nodes AS destination ON destination.id = :join
                WHERE child.id = :token AND child.instance_id = :instance AND parent.finished_at IS NULL
                  AND split.node_type = 'PARALLEL_SPLIT' AND split.config_json ->> 'joinNodeKey' = destination.node_key
                """).param("join", join.id()).param("token", token).param("instance", run.instance())
                .query((row, index) -> new Parent(row.getObject("id", UUID.class),
                        row.getObject("current_node_id", UUID.class))).optional()
                .orElseThrow(() -> new WorkflowExecutionService.EngineFailure("A branch reached a join other than its split's join."));
        boolean waiting = jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM execution_tokens WHERE instance_id = :instance AND parent_token_id = :parent
                    AND finished_at IS NULL AND current_node_id <> :join)
                """).param("instance", run.instance()).param("parent", parent.token()).param("join", join.id())
                .query(Boolean.class).single();
        if (waiting) {
            return null;
        }
        jdbc.sql("""
                UPDATE execution_tokens SET finished_at = CURRENT_TIMESTAMP
                WHERE instance_id = :instance AND parent_token_id = :parent AND finished_at IS NULL
                """).param("instance", run.instance()).param("parent", parent.token()).update();
        moveToken(run.instance(), parent.token(), parent.split(), join);
        events.append(run.org(), run.instance(), run.actor(), "PARALLEL_JOIN_RELEASED", join.id(), null);
        return parent;
    }

    private UUID createToken(Run run, UUID node, UUID parent) {
        UUID token = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO execution_tokens
                    (id, organization_id, instance_id, template_version_id, current_node_id, parent_token_id)
                VALUES (:id, :org, :instance, :version, :node, :parent)
                """).param("id", token).param("org", run.org()).param("instance", run.instance())
                .param("version", run.version()).param("node", node).param("parent", parent).update();
        return token;
    }

    private List<Destination> destinations(UUID versionId, UUID currentNode, String outcome) {
        return jdbc.sql("""
                SELECT node.id, node.node_type, node.config_json ->> 'outcome' AS outcome,
                    CASE WHEN node.node_type = 'APPROVAL' THEN node.config_json #>> '{approver,type}'
                         ELSE node.config_json #>> '{assignee,type}' END AS assignee_type,
                    CASE WHEN node.node_type = 'APPROVAL' THEN node.config_json #>> '{approver,id}'
                         ELSE node.config_json #>> '{assignee,id}' END AS assignee_id,
                    node.config_json::text AS config
                FROM workflow_edges AS edge JOIN workflow_nodes AS node
                  ON node.template_version_id = edge.template_version_id AND node.id = edge.target_node_id
                WHERE edge.template_version_id = :version AND edge.source_node_id = :current AND
                    CASE WHEN CAST(:outcome AS text) IS NULL THEN edge.condition_json IS NULL
                         ELSE edge.condition_json = jsonb_build_object('outcome', CAST(:outcome AS text)) END
                ORDER BY edge.edge_key
                """).param("version", versionId).param("current", currentNode).param("outcome", outcome)
                .query((row, index) -> new Destination(
                        row.getObject("id", UUID.class), row.getString("node_type"), row.getString("outcome"),
                        row.getString("assignee_type"), row.getString("assignee_id"),
                        row.getString("config"))).list();
    }

    private void moveToken(UUID instanceId, UUID tokenId, UUID currentNode, Destination next) {
        int moved = jdbc.sql("""
                UPDATE execution_tokens SET current_node_id = :next,
                    finished_at = CASE WHEN :terminal THEN CURRENT_TIMESTAMP ELSE NULL END
                WHERE id = :id AND instance_id = :instance AND current_node_id = :current AND finished_at IS NULL
                  AND EXISTS (SELECT 1 FROM workflow_instances WHERE id = :instance AND status = 'RUNNING')
                """).param("next", next.id()).param("terminal", "END".equals(next.type())).param("id", tokenId)
                .param("instance", instanceId).param("current", currentNode).update();
        if (moved != 1) {
            throw new WorkflowExecutionService.Conflict("The execution token is no longer at this node.");
        }
    }

    private String decisionOutcome(Run run, Destination decision) {
        String context = jdbc.sql("""
                WITH RECURSIVE predecessors(id) AS (
                    SELECT source_node_id FROM workflow_edges WHERE template_version_id = :version AND target_node_id = :node
                    UNION
                    SELECT edge.source_node_id FROM workflow_edges AS edge JOIN predecessors AS p ON p.id = edge.target_node_id
                    WHERE edge.template_version_id = :version
                )
                SELECT jsonb_build_object('input', i.input_json, 'tasks', COALESCE((
                    SELECT jsonb_object_agg(n.node_key, t.output_json)
                    FROM tasks AS t JOIN workflow_nodes AS n ON n.id = t.node_id
                    WHERE t.instance_id = i.id AND t.status = 'COMPLETED'
                      AND t.node_id IN (SELECT id FROM predecessors)
                ), '{}'::jsonb))::text
                FROM workflow_instances AS i WHERE i.id = :id
                """).param("id", run.instance()).param("version", run.version()).param("node", decision.id())
                .query(String.class).single();
        return evaluator.matches(json.readTree(decision.config()), json.readTree(context)) ? "TRUE" : "FALSE";
    }

    private UUID createTask(UUID organizationId, UUID instanceId, UUID versionId, UUID tokenId, Destination node) {
        UUID assignee;
        try {
            assignee = UUID.fromString(node.assigneeId());
        } catch (IllegalArgumentException | NullPointerException exception) {
            throw new WorkflowExecutionService.EngineFailure("The task requires a valid assignment.");
        }
        UUID user = null;
        UUID team = null;
        if ("USER".equals(node.assigneeType())) {
            user = jdbc.sql("""
                    SELECT account.id FROM organization_memberships AS member JOIN users AS account ON account.id = member.user_id
                    WHERE member.organization_id = :org AND account.id = :id AND member.status = 'ACTIVE' AND account.status = 'ACTIVE'
                    FOR SHARE OF account, member
                    """).param("org", organizationId).param("id", assignee).query(UUID.class).optional()
                    .orElseThrow(() -> new WorkflowExecutionService.EngineFailure("The task's assigned user is no longer active."));
        } else if ("TEAM".equals(node.assigneeType())) {
            team = jdbc.sql("SELECT id FROM teams WHERE organization_id = :org AND id = :id")
                    .param("org", organizationId).param("id", assignee).query(UUID.class).optional()
                    .orElseThrow(() -> new WorkflowExecutionService.EngineFailure("The task's assigned team is unavailable."));
        } else {
            throw new WorkflowExecutionService.EngineFailure("The task requires a USER or TEAM assignment.");
        }
        var config = json.readTree(node.config());
        var escalation = config.path("escalation");
        Integer dueHours = configuredHours(config.path("dueInHours"));
        Integer reminderHours = configuredHours(config.path("reminderBeforeHours"));
        Integer escalationHours = configuredHours(escalation.path("afterOverdueHours"));
        UUID task = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO tasks (id, organization_id, instance_id, template_version_id, token_id, node_id,
                    assignee_user_id, assignee_team_id, due_at, reminder_at, escalation_at, escalation_role)
                VALUES (:id, :org, :instance, :version, :token, :node, :user, :team,
                    CURRENT_TIMESTAMP + CAST(:hours AS integer) * INTERVAL '1 hour',
                    CURRENT_TIMESTAMP + (CAST(:hours AS integer) - CAST(:reminder AS integer)) * INTERVAL '1 hour',
                    CURRENT_TIMESTAMP + (CAST(:hours AS integer) + CAST(:delay AS integer)) * INTERVAL '1 hour',
                    :role)
                """).param("id", task).param("org", organizationId).param("instance", instanceId)
                .param("version", versionId).param("token", tokenId).param("node", node.id())
                .param("user", user).param("team", team).param("hours", dueHours)
                .param("reminder", reminderHours).param("delay", escalationHours)
                .param("role", escalation.path("role").asString(null)).update();
        return task;
    }

    private Integer configuredHours(tools.jackson.databind.JsonNode value) {
        return value.isNumber() ? value.decimalValue().intValueExact() : null;
    }

    private record Run(UUID org, UUID instance, UUID version, UUID actor) {
    }

    private record Branch(UUID token, UUID split, Destination destination) {
    }

    private record Parent(UUID token, UUID split) {
    }

    private record Destination(UUID id, String type, String outcome, String assigneeType, String assigneeId,
                               String config) {
    }
}
