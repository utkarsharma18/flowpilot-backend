ALTER TABLE organization_memberships ADD CONSTRAINT organization_memberships_org_id_uk UNIQUE (organization_id, id);

CREATE TABLE roles (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id UUID NOT NULL REFERENCES organizations (id),
    code VARCHAR(50) NOT NULL,
    UNIQUE (organization_id, code),
    UNIQUE (organization_id, id)
);

CREATE TABLE permissions (
    code VARCHAR(100) PRIMARY KEY
);

CREATE TABLE role_permissions (
    role_id UUID NOT NULL REFERENCES roles (id),
    permission_code VARCHAR(100) NOT NULL REFERENCES permissions (code),
    PRIMARY KEY (role_id, permission_code)
);

CREATE TABLE membership_roles (
    organization_id UUID NOT NULL,
    membership_id UUID NOT NULL,
    role_id UUID NOT NULL,
    PRIMARY KEY (membership_id, role_id),
    FOREIGN KEY (organization_id, membership_id) REFERENCES organization_memberships (organization_id, id),
    FOREIGN KEY (organization_id, role_id) REFERENCES roles (organization_id, id)
);

INSERT INTO permissions (code) VALUES
    ('organization:read'), ('team:read'), ('team:manage'), ('membership:manage'), ('role:assign');

CREATE PROCEDURE seed_organization_roles(target_organization UUID)
LANGUAGE SQL AS $$
    INSERT INTO roles (organization_id, code)
    VALUES (target_organization, 'OWNER'), (target_organization, 'ADMIN'), (target_organization, 'MEMBER')
    ON CONFLICT (organization_id, code) DO NOTHING;

    INSERT INTO role_permissions (role_id, permission_code)
    SELECT role.id, permission.code FROM roles AS role CROSS JOIN permissions AS permission
    WHERE role.organization_id = target_organization AND (
        permission.code IN ('organization:read', 'team:read') AND role.code IN ('OWNER', 'ADMIN', 'MEMBER')
        OR permission.code IN ('team:manage', 'membership:manage') AND role.code IN ('OWNER', 'ADMIN')
        OR permission.code = 'role:assign' AND role.code = 'OWNER'
    ) ON CONFLICT DO NOTHING;
$$;

DO $$
DECLARE organization UUID;
BEGIN
    FOR organization IN SELECT id FROM organizations LOOP
        CALL seed_organization_roles(organization);
    END LOOP;
END;
$$;

INSERT INTO membership_roles (organization_id, membership_id, role_id)
SELECT member.organization_id, member.id, role.id
FROM organization_memberships AS member JOIN roles AS role ON role.organization_id = member.organization_id
WHERE member.status IN ('ACTIVE', 'SUSPENDED')
  AND role.code = CASE WHEN member.is_creator THEN 'OWNER' ELSE 'MEMBER' END;
