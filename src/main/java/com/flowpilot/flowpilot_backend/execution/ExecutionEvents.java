package com.flowpilot.flowpilot_backend.execution;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.time.OffsetDateTime;
import java.util.UUID;

@Component
class ExecutionEvents {
    private final JdbcClient jdbc;

    ExecutionEvents(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    void append(UUID org, UUID instance, UUID actor, String type, UUID node, UUID task) {
        jdbc.sql("""
                INSERT INTO workflow_execution_events (organization_id, instance_id, actor_id, event_type, node_id, task_id)
                VALUES (:org, :instance, :actor, :type, :node, :task)
                """).param("org", org).param("instance", instance).param("actor", actor)
                .param("type", type).param("node", node).param("task", task).update();
    }

    WorkflowExecutionService.Page<Event> history(UUID org, UUID instance, int page, int size) {
        var items = jdbc.sql("""
                SELECT id, actor_id, event_type, node_id, task_id, occurred_at FROM workflow_execution_events
                WHERE organization_id = :org AND instance_id = :instance ORDER BY id LIMIT :size OFFSET :offset
                """).param("org", org).param("instance", instance).param("size", size)
                .param("offset", (long) page * size).query((row, index) -> new Event(
                        row.getLong("id"), row.getObject("actor_id", UUID.class), row.getString("event_type"),
                        row.getObject("node_id", UUID.class), row.getObject("task_id", UUID.class),
                        row.getObject("occurred_at", OffsetDateTime.class))).list();
        long total = jdbc.sql("""
                SELECT count(*) FROM workflow_execution_events WHERE organization_id = :org AND instance_id = :instance
                """).param("org", org).param("instance", instance).query(Long.class).single();
        return new WorkflowExecutionService.Page<>(items, page, size, total, Math.ceilDiv(total, size));
    }

    record Event(long id, UUID actorId, String eventType, UUID nodeId, UUID taskId, OffsetDateTime occurredAt) {
    }
}
