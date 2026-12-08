ALTER TABLE organization_memberships ADD COLUMN is_creator BOOLEAN NOT NULL DEFAULT FALSE;

-- V5 created one active membership per new organization and exposed no other membership writes.
UPDATE organization_memberships AS membership
SET is_creator = TRUE
WHERE membership.status = 'ACTIVE' AND NOT EXISTS (
    SELECT 1 FROM organization_memberships AS other
    WHERE other.organization_id = membership.organization_id AND other.id <> membership.id
);

CREATE UNIQUE INDEX organization_memberships_one_creator_idx
    ON organization_memberships (organization_id) WHERE is_creator;

ALTER TABLE organization_memberships ADD CONSTRAINT organization_memberships_creator_active_check
    CHECK (NOT is_creator OR status = 'ACTIVE');
