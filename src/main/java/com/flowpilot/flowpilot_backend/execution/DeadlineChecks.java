package com.flowpilot.flowpilot_backend.execution;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
public class DeadlineChecks {
    @Configuration(proxyBeanMethods = false)
    @EnableScheduling
    @ConditionalOnProperty(name = "flowpilot.sla.enabled", matchIfMissing = true)
    static class Scheduling {
    }

    private final JdbcClient jdbc;

    DeadlineChecks(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Scheduled(fixedDelayString = "${flowpilot.sla.check-delay:PT30S}")
    @Transactional
    public void check() {
        jdbc.sql("""
                WITH candidates AS (
                    SELECT id,
                        reminder_at <= CURRENT_TIMESTAMP AND due_at > CURRENT_TIMESTAMP AND reminded_at IS NULL AS remind,
                        due_at <= CURRENT_TIMESTAMP AND overdue_at IS NULL AS mark_overdue,
                        escalation_at <= CURRENT_TIMESTAMP AND escalated_at IS NULL AS escalate
                    FROM tasks
                    WHERE status IN ('ASSIGNED', 'IN_PROGRESS') AND due_at IS NOT NULL AND (
                        (reminder_at <= CURRENT_TIMESTAMP AND due_at > CURRENT_TIMESTAMP AND reminded_at IS NULL)
                        OR (due_at <= CURRENT_TIMESTAMP AND overdue_at IS NULL)
                        OR (escalation_at <= CURRENT_TIMESTAMP AND escalated_at IS NULL))
                    ORDER BY due_at, id LIMIT 200 FOR NO KEY UPDATE SKIP LOCKED
                ), changed AS (
                    UPDATE tasks AS task SET
                        reminded_at = CASE WHEN candidates.remind THEN CURRENT_TIMESTAMP ELSE task.reminded_at END,
                        overdue_at = CASE WHEN candidates.mark_overdue THEN CURRENT_TIMESTAMP ELSE task.overdue_at END,
                        escalated_at = CASE WHEN candidates.escalate THEN CURRENT_TIMESTAMP ELSE task.escalated_at END
                    FROM candidates WHERE task.id = candidates.id
                    RETURNING task.*, candidates.remind, candidates.mark_overdue, candidates.escalate
                )
                INSERT INTO workflow_execution_events (organization_id, instance_id, event_type, node_id, task_id)
                SELECT organization_id, instance_id, milestone.event_type, node_id, changed.id
                FROM changed CROSS JOIN LATERAL (
                    VALUES (1, 'TASK_DEADLINE_REMINDER', remind),
                           (2, 'TASK_OVERDUE', mark_overdue), (3, 'TASK_ESCALATED', escalate)
                ) AS milestone(sequence, event_type, reached)
                WHERE milestone.reached
                ORDER BY changed.id, milestone.sequence
                """).update();
    }
}

