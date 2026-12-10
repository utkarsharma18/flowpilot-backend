INSERT INTO permissions (code) VALUES ('workflow:manage');

CREATE FUNCTION grant_workflow_management_to_role() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.code IN ('OWNER', 'ADMIN') THEN
        INSERT INTO role_permissions (role_id, permission_code) VALUES (NEW.id, 'workflow:manage');
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER roles_grant_workflow_management
AFTER INSERT ON roles FOR EACH ROW EXECUTE FUNCTION grant_workflow_management_to_role();

INSERT INTO role_permissions (role_id, permission_code)
SELECT id, 'workflow:manage' FROM roles WHERE code IN ('OWNER', 'ADMIN');
