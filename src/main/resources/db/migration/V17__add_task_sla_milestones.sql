ALTER TABLE tasks
    ADD COLUMN reminder_at TIMESTAMPTZ,
    ADD COLUMN escalation_at TIMESTAMPTZ,
    ADD COLUMN escalation_role VARCHAR(10),
    ADD COLUMN reminded_at TIMESTAMPTZ,
    ADD COLUMN overdue_at TIMESTAMPTZ,
    ADD COLUMN escalated_at TIMESTAMPTZ,
    ADD CONSTRAINT tasks_escalation_rule_check CHECK (
        (escalation_at IS NULL) = (escalation_role IS NULL)
        AND (escalation_at IS NULL OR (due_at IS NOT NULL AND escalation_at >= due_at))
        AND (escalation_role IS NULL OR escalation_role IN ('OWNER', 'ADMIN'))
    );

CREATE INDEX tasks_sla_pending_idx ON tasks (organization_id, due_at, id)
    WHERE status IN ('ASSIGNED', 'IN_PROGRESS') AND due_at IS NOT NULL;

ALTER TABLE workflow_execution_events ALTER COLUMN actor_id DROP NOT NULL;

