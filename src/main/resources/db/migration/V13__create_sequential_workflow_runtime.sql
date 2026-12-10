ALTER TABLE workflow_templates ADD CONSTRAINT workflow_templates_org_id_uk UNIQUE (organization_id, id);
ALTER TABLE workflow_template_versions ADD CONSTRAINT workflow_versions_template_id_uk UNIQUE (template_id, id);

CREATE TABLE workflow_instances (
    id UUID PRIMARY KEY,
    organization_id UUID NOT NULL,
    template_id UUID NOT NULL,
    template_version_id UUID NOT NULL,
    started_by UUID NOT NULL REFERENCES users (id),
    status VARCHAR(20) NOT NULL DEFAULT 'RUNNING' CHECK (status IN ('RUNNING', 'COMPLETED', 'REJECTED', 'CANCELLED')),
    input_json JSONB NOT NULL DEFAULT '{}' CHECK (jsonb_typeof(input_json) = 'object'),
    started_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    finished_at TIMESTAMPTZ,
    CHECK ((status = 'RUNNING') = (finished_at IS NULL)),
    UNIQUE (organization_id, id, template_version_id),
    FOREIGN KEY (organization_id, template_id) REFERENCES workflow_templates (organization_id, id),
    FOREIGN KEY (template_id, template_version_id) REFERENCES workflow_template_versions (template_id, id)
);

CREATE INDEX workflow_instances_org_started_idx ON workflow_instances (organization_id, started_at DESC, id);

CREATE TABLE execution_tokens (
    id UUID PRIMARY KEY,
    organization_id UUID NOT NULL,
    instance_id UUID NOT NULL,
    template_version_id UUID NOT NULL,
    current_node_id UUID NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    finished_at TIMESTAMPTZ,
    UNIQUE (instance_id, id),
    FOREIGN KEY (organization_id, instance_id, template_version_id)
        REFERENCES workflow_instances (organization_id, id, template_version_id),
    FOREIGN KEY (template_version_id, current_node_id) REFERENCES workflow_nodes (template_version_id, id)
);

CREATE UNIQUE INDEX execution_tokens_one_active_idx ON execution_tokens (instance_id) WHERE finished_at IS NULL;

CREATE TABLE tasks (
    id UUID PRIMARY KEY,
    organization_id UUID NOT NULL,
    instance_id UUID NOT NULL,
    template_version_id UUID NOT NULL,
    token_id UUID NOT NULL,
    node_id UUID NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'ASSIGNED' CHECK (status IN ('ASSIGNED', 'IN_PROGRESS', 'COMPLETED')),
    assignee_user_id UUID,
    assignee_team_id UUID,
    output_json JSONB CHECK (jsonb_typeof(output_json) = 'object'),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    due_at TIMESTAMPTZ,
    completed_at TIMESTAMPTZ,
    CHECK (assignee_user_id IS NOT NULL OR assignee_team_id IS NOT NULL),
    CHECK (status = 'ASSIGNED' OR assignee_user_id IS NOT NULL),
    CHECK ((status = 'COMPLETED') = (completed_at IS NOT NULL AND output_json IS NOT NULL)),
    UNIQUE (token_id, node_id),
    FOREIGN KEY (organization_id, instance_id, template_version_id)
        REFERENCES workflow_instances (organization_id, id, template_version_id),
    FOREIGN KEY (instance_id, token_id) REFERENCES execution_tokens (instance_id, id),
    FOREIGN KEY (template_version_id, node_id) REFERENCES workflow_nodes (template_version_id, id),
    FOREIGN KEY (organization_id, assignee_user_id) REFERENCES organization_memberships (organization_id, user_id),
    FOREIGN KEY (organization_id, assignee_team_id) REFERENCES teams (organization_id, id)
);

CREATE INDEX tasks_org_assignee_idx ON tasks (organization_id, assignee_user_id, created_at DESC, id);
CREATE INDEX tasks_org_team_queue_idx ON tasks (organization_id, assignee_team_id, created_at DESC, id)
    WHERE assignee_user_id IS NULL;

INSERT INTO permissions (code) VALUES ('workflow:run');

CREATE OR REPLACE FUNCTION grant_workflow_management_to_role() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.code IN ('OWNER', 'ADMIN') THEN
        INSERT INTO role_permissions (role_id, permission_code) VALUES (NEW.id, 'workflow:manage');
    END IF;
    IF NEW.code IN ('OWNER', 'ADMIN', 'MEMBER') THEN
        INSERT INTO role_permissions (role_id, permission_code) VALUES (NEW.id, 'workflow:run');
    END IF;
    RETURN NEW;
END;
$$;

INSERT INTO role_permissions (role_id, permission_code)
SELECT id, 'workflow:run' FROM roles WHERE code IN ('OWNER', 'ADMIN', 'MEMBER');
