ALTER TABLE workflow_instances
    ADD COLUMN revision BIGINT NOT NULL DEFAULT 0,
    DROP CONSTRAINT workflow_instances_status_check,
    ADD CONSTRAINT workflow_instances_status_check
        CHECK (status IN ('RUNNING', 'COMPLETED', 'REJECTED', 'CANCELLED', 'FAILED')),
    ADD COLUMN failure_reason TEXT,
    ADD CONSTRAINT workflow_instances_failure_check CHECK ((status = 'FAILED') = (failure_reason IS NOT NULL)),
    ADD CONSTRAINT workflow_instances_org_id_uk UNIQUE (organization_id, id);

ALTER TABLE tasks
    DROP CONSTRAINT tasks_status_check,
    DROP CONSTRAINT tasks_check1,
    ADD CONSTRAINT tasks_status_check CHECK (status IN ('ASSIGNED', 'IN_PROGRESS', 'COMPLETED', 'CANCELLED')),
    ADD CONSTRAINT tasks_assignee_check CHECK (status IN ('ASSIGNED', 'CANCELLED') OR assignee_user_id IS NOT NULL);

CREATE TABLE workflow_execution_events (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    organization_id UUID NOT NULL,
    instance_id UUID NOT NULL,
    actor_id UUID NOT NULL REFERENCES users (id),
    event_type VARCHAR(40) NOT NULL,
    node_id UUID REFERENCES workflow_nodes (id),
    task_id UUID REFERENCES tasks (id),
    occurred_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    FOREIGN KEY (organization_id, instance_id) REFERENCES workflow_instances (organization_id, id)
);

CREATE INDEX workflow_execution_events_instance_idx ON workflow_execution_events (organization_id, instance_id, id);

CREATE TABLE workflow_command_receipts (
    organization_id UUID NOT NULL REFERENCES organizations (id),
    account_id UUID NOT NULL REFERENCES users (id),
    idempotency_key VARCHAR(128) NOT NULL,
    command VARCHAR(100) NOT NULL,
    request_body JSONB NOT NULL,
    response_body TEXT,
    PRIMARY KEY (organization_id, account_id, idempotency_key)
);
