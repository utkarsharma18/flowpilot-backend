package com.flowpilot.flowpilot_backend.organization;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;

import java.util.UUID;

@Component
public class OrganizationAccess {
    private final JdbcClient jdbc;

    OrganizationAccess(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public boolean checkPermission(UUID organizationId, UUID callerId, String permission, boolean writeLock) {
        String lock = writeLock ? "FOR UPDATE OF org FOR SHARE OF account" : "FOR SHARE OF org, member, account";
        var membership = jdbc.sql("""
                SELECT member.id FROM organizations AS org
                JOIN organization_memberships AS member ON member.organization_id = org.id
                JOIN users AS account ON account.id = member.user_id
                WHERE org.id = :organizationId AND account.id = :callerId
                  AND org.status = 'ACTIVE' AND account.status = 'ACTIVE' AND member.status = 'ACTIVE'
                """ + lock).param("organizationId", organizationId).param("callerId", callerId)
                .query(UUID.class).optional();
        if (membership.isEmpty()) {
            return false;
        }
        boolean granted = jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM membership_roles AS grant_entry
                    JOIN role_permissions AS permission ON permission.role_id = grant_entry.role_id
                    WHERE grant_entry.organization_id = :org AND grant_entry.membership_id = :member
                      AND permission.permission_code = :permission)
                """).param("org", organizationId).param("member", membership.orElseThrow())
                .param("permission", permission).query(Boolean.class).single();
        if (!granted) {
            throw new AccessDeniedException("The organization permission is required.");
        }
        return true;
    }

    int grantBuiltInRole(UUID organizationId, UUID membershipId, String role) {
        return jdbc.sql("""
                INSERT INTO membership_roles (organization_id, membership_id, role_id)
                SELECT organization_id, :member, id FROM roles WHERE organization_id = :org AND code = :role
                ON CONFLICT DO NOTHING
                """).param("org", organizationId).param("member", membershipId).param("role", role).update();
    }
}
