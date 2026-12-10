ALTER TABLE tasks ADD CONSTRAINT tasks_organization_id_uk UNIQUE (organization_id, id);

CREATE TABLE task_comments (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    organization_id UUID NOT NULL,
    task_id UUID NOT NULL,
    author_id UUID NOT NULL REFERENCES users (id),
    body VARCHAR(4000) NOT NULL CHECK (length(trim(body)) > 0),
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    FOREIGN KEY (organization_id, task_id) REFERENCES tasks (organization_id, id)
);

CREATE TABLE task_attachments (
    id UUID PRIMARY KEY,
    organization_id UUID NOT NULL,
    task_id UUID NOT NULL,
    uploader_id UUID NOT NULL REFERENCES users (id),
    filename VARCHAR(255) NOT NULL,
    content_type VARCHAR(120) NOT NULL,
    content BYTEA NOT NULL CHECK (octet_length(content) BETWEEN 1 AND 5242880),
    size_bytes INTEGER GENERATED ALWAYS AS (octet_length(content)) STORED,
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    FOREIGN KEY (organization_id, task_id) REFERENCES tasks (organization_id, id)
);

CREATE TABLE task_assignment_history (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    organization_id UUID NOT NULL,
    task_id UUID NOT NULL,
    actor_id UUID REFERENCES users (id),
    kind VARCHAR(20) NOT NULL CHECK (kind IN ('BASELINE', 'ASSIGNED', 'CLAIMED', 'REASSIGNED')),
    previous_user_id UUID REFERENCES users (id),
    previous_team_id UUID,
    user_id UUID REFERENCES users (id),
    team_id UUID,
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    FOREIGN KEY (organization_id, task_id) REFERENCES tasks (organization_id, id),
    CHECK (user_id IS NOT NULL OR team_id IS NOT NULL)
);

INSERT INTO task_assignment_history (organization_id, task_id, kind, user_id, team_id)
SELECT organization_id, id, 'BASELINE', assignee_user_id, assignee_team_id FROM tasks;

CREATE INDEX task_comments_task_idx ON task_comments (organization_id, task_id, id DESC);
CREATE INDEX task_attachments_task_idx ON task_attachments (organization_id, task_id, created_at DESC, id);
CREATE INDEX task_assignment_history_task_idx ON task_assignment_history (organization_id, task_id, id DESC);

CREATE FUNCTION record_task_assignment_event() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    INSERT INTO task_assignment_history (organization_id, task_id, actor_id, kind, previous_team_id, user_id, team_id)
    SELECT NEW.organization_id, task.id, NEW.actor_id,
        CASE WHEN NEW.event_type = 'TASK_CLAIMED' THEN 'CLAIMED' ELSE 'ASSIGNED' END,
        CASE WHEN NEW.event_type = 'TASK_CLAIMED' THEN task.assignee_team_id ELSE NULL END,
        task.assignee_user_id, task.assignee_team_id
    FROM tasks AS task WHERE task.id = NEW.task_id AND task.organization_id = NEW.organization_id;
    RETURN NEW;
END;
$$;

CREATE TRIGGER record_task_assignment_event AFTER INSERT ON workflow_execution_events
FOR EACH ROW WHEN (NEW.event_type IN ('TASK_ASSIGNED', 'TASK_CLAIMED'))
EXECUTE FUNCTION record_task_assignment_event();

