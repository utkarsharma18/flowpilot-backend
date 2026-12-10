CREATE TABLE organization_audit_events (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    organization_id UUID NOT NULL REFERENCES organizations (id),
    actor_id UUID NOT NULL REFERENCES users (id),
    event_type VARCHAR(50) NOT NULL,
    resource_type VARCHAR(30) NOT NULL,
    resource_id UUID NOT NULL,
    occurred_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp()
);
CREATE INDEX organization_audit_recent_idx ON organization_audit_events (organization_id, occurred_at DESC, id DESC);
CREATE INDEX execution_events_org_recent_idx ON workflow_execution_events (organization_id, occurred_at DESC, id DESC);
CREATE INDEX tasks_analytics_completed_idx ON tasks (organization_id, completed_at) WHERE status = 'COMPLETED';

