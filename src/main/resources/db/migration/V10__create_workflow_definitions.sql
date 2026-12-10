CREATE TABLE workflow_templates (
    id UUID PRIMARY KEY,
    organization_id UUID NOT NULL REFERENCES organizations (id),
    name VARCHAR(180) NOT NULL,
    description TEXT,
    category VARCHAR(80),
    status VARCHAR(20) NOT NULL DEFAULT 'DRAFT' CHECK (status IN ('DRAFT', 'PUBLISHED', 'ARCHIVED')),
    created_by UUID NOT NULL REFERENCES users (id),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX workflow_templates_org_status_updated_idx
    ON workflow_templates (organization_id, status, updated_at DESC);

CREATE TABLE workflow_template_versions (
    id UUID PRIMARY KEY,
    template_id UUID NOT NULL REFERENCES workflow_templates (id),
    version_number INTEGER NOT NULL CHECK (version_number > 0),
    status VARCHAR(20) NOT NULL DEFAULT 'DRAFT' CHECK (status IN ('DRAFT', 'PUBLISHED')),
    definition_json JSONB,
    published_by UUID REFERENCES users (id),
    published_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (template_id, version_number),
    CONSTRAINT workflow_versions_publication_check CHECK (
        (status = 'DRAFT' AND definition_json IS NULL AND published_by IS NULL AND published_at IS NULL)
        OR (status = 'PUBLISHED' AND jsonb_typeof(definition_json) = 'object'
            AND definition_json IS NOT NULL AND published_by IS NOT NULL AND published_at IS NOT NULL)
    )
);

CREATE UNIQUE INDEX workflow_versions_one_draft_idx ON workflow_template_versions (template_id) WHERE status = 'DRAFT';

CREATE TABLE workflow_nodes (
    id UUID PRIMARY KEY,
    template_version_id UUID NOT NULL REFERENCES workflow_template_versions (id),
    node_key VARCHAR(100) NOT NULL,
    node_type VARCHAR(30) NOT NULL CHECK (node_type IN ('START', 'END', 'TASK', 'APPROVAL', 'DECISION')),
    name VARCHAR(180) NOT NULL,
    config_json JSONB NOT NULL DEFAULT '{}' CHECK (jsonb_typeof(config_json) = 'object'),
    position_x NUMERIC,
    position_y NUMERIC,
    UNIQUE (template_version_id, node_key),
    UNIQUE (template_version_id, id)
);

CREATE TABLE workflow_edges (
    id UUID PRIMARY KEY,
    template_version_id UUID NOT NULL REFERENCES workflow_template_versions (id),
    edge_key VARCHAR(100) NOT NULL,
    source_node_id UUID NOT NULL,
    target_node_id UUID NOT NULL,
    label VARCHAR(120),
    condition_json JSONB CHECK (jsonb_typeof(condition_json) = 'object'),
    UNIQUE (template_version_id, edge_key),
    CONSTRAINT workflow_edges_source_fk FOREIGN KEY (template_version_id, source_node_id)
        REFERENCES workflow_nodes (template_version_id, id),
    CONSTRAINT workflow_edges_target_fk FOREIGN KEY (template_version_id, target_node_id)
        REFERENCES workflow_nodes (template_version_id, id)
);
