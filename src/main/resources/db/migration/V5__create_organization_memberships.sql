CREATE TABLE organization_memberships (
    id UUID PRIMARY KEY,
    organization_id UUID NOT NULL REFERENCES organizations (id) ON DELETE RESTRICT,
    user_id UUID NOT NULL REFERENCES users (id) ON DELETE RESTRICT,
    status VARCHAR(20) NOT NULL,
    joined_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT organization_memberships_org_user_uk UNIQUE (organization_id, user_id),
    CONSTRAINT organization_memberships_status_check
        CHECK (status IN ('INVITED', 'ACTIVE', 'SUSPENDED', 'REMOVED')),
    CONSTRAINT organization_memberships_active_joined_check
        CHECK (status <> 'ACTIVE' OR joined_at IS NOT NULL)
);

CREATE INDEX organization_memberships_user_org_idx ON organization_memberships (user_id, organization_id);
