CREATE TABLE notifications (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    organization_id UUID NOT NULL REFERENCES organizations (id),
    recipient_id UUID NOT NULL REFERENCES users (id),
    event_id BIGINT NOT NULL REFERENCES workflow_execution_events (id),
    kind VARCHAR(40) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    read_at TIMESTAMPTZ,
    UNIQUE (event_id, recipient_id)
);

CREATE INDEX notifications_inbox_idx ON notifications (organization_id, recipient_id, id DESC);
CREATE INDEX notifications_unread_idx ON notifications (organization_id, recipient_id, id DESC) WHERE read_at IS NULL;

CREATE FUNCTION notify_execution_event() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.event_type IN ('WORKFLOW_COMPLETED', 'WORKFLOW_REJECTED') THEN
        INSERT INTO notifications (organization_id, recipient_id, event_id, kind)
        SELECT NEW.organization_id, instance.started_by, NEW.id, NEW.event_type
        FROM workflow_instances AS instance
        JOIN organization_memberships AS member ON member.organization_id = instance.organization_id
            AND member.user_id = instance.started_by AND member.status = 'ACTIVE'
        JOIN users AS account ON account.id = member.user_id AND account.status = 'ACTIVE'
        WHERE instance.id = NEW.instance_id AND instance.organization_id = NEW.organization_id
        ON CONFLICT (event_id, recipient_id) DO NOTHING;
        RETURN NEW;
    END IF;
    INSERT INTO notifications (organization_id, recipient_id, event_id, kind)
    SELECT NEW.organization_id, account.id, NEW.id,
           CASE WHEN NEW.event_type = 'TASK_ASSIGNED' AND node.node_type = 'APPROVAL'
               THEN 'APPROVAL_REQUIRED' ELSE NEW.event_type END
    FROM tasks AS task
    JOIN workflow_nodes AS node ON node.id = task.node_id
    JOIN organization_memberships AS member ON member.organization_id = task.organization_id AND member.status = 'ACTIVE'
    JOIN users AS account ON account.id = member.user_id AND account.status = 'ACTIVE'
    WHERE task.id = NEW.task_id AND task.organization_id = NEW.organization_id AND (
        (NEW.event_type IN ('TASK_ASSIGNED', 'TASK_DEADLINE_REMINDER', 'TASK_OVERDUE') AND
            (task.assignee_user_id = account.id OR (task.assignee_user_id IS NULL AND EXISTS (
                SELECT 1 FROM team_members AS team
                WHERE team.organization_id = task.organization_id AND team.team_id = task.assignee_team_id
                  AND team.user_id = account.id))))
        OR (NEW.event_type = 'TASK_ESCALATED' AND EXISTS (
            SELECT 1 FROM membership_roles AS grant_entry JOIN roles AS role ON role.id = grant_entry.role_id
            WHERE grant_entry.organization_id = task.organization_id AND grant_entry.membership_id = member.id
              AND role.code = task.escalation_role))
    )
    ON CONFLICT (event_id, recipient_id) DO NOTHING;
    RETURN NEW;
END;
$$;

CREATE TRIGGER notify_execution_event AFTER INSERT ON workflow_execution_events
FOR EACH ROW WHEN (NEW.event_type IN ('TASK_ASSIGNED', 'TASK_DEADLINE_REMINDER', 'TASK_OVERDUE', 'TASK_ESCALATED',
    'WORKFLOW_COMPLETED', 'WORKFLOW_REJECTED'))
EXECUTE FUNCTION notify_execution_event();

