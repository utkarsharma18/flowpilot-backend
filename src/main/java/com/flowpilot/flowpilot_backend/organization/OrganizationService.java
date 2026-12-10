package com.flowpilot.flowpilot_backend.organization;

import com.flowpilot.flowpilot_backend.web.RequiresCurrentAccount;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
@RequiresCurrentAccount
class OrganizationService {
    private final OrganizationRepository organizations;
    private final JdbcClient jdbc;
    private final OrganizationAccess access;

    OrganizationService(OrganizationRepository organizations, JdbcClient jdbc, OrganizationAccess access) {
        this.organizations = organizations;
        this.jdbc = jdbc;
        this.access = access;
    }

    @Transactional
    public Optional<OrganizationResponse> create(UUID accountId, String name, String slug) {
        // Hold the account row through creation so suspension cannot race the membership insert.
        jdbc.sql("SELECT id FROM users WHERE id = :id AND status = 'ACTIVE' FOR SHARE")
                .param("id", accountId).query(UUID.class).optional()
                .orElseThrow(InactiveCreatorException::new);

        var organization = jdbc.sql("""
                INSERT INTO organizations (id, name, slug) VALUES (:id, :name, :slug)
                ON CONFLICT (slug) DO NOTHING
                RETURNING id, name, slug, status
                """)
                .param("id", UUID.randomUUID()).param("name", name).param("slug", slug)
                .query((row, index) -> new OrganizationResponse(row.getObject("id", UUID.class),
                        row.getString("name"), row.getString("slug"), row.getString("status")))
                .optional();
        organization.ifPresent(created -> {
            UUID membershipId = UUID.randomUUID();
            jdbc.sql("""
                INSERT INTO organization_memberships (id, organization_id, user_id, status, joined_at, is_creator)
                VALUES (:id, :organizationId, :userId, 'ACTIVE', CURRENT_TIMESTAMP, TRUE)
                """).param("id", membershipId).param("organizationId", created.id())
                    .param("userId", accountId).update();
            jdbc.sql("CALL seed_organization_roles(:org)").param("org", created.id()).update();
            access.grantBuiltInRole(created.id(), membershipId, "OWNER");
        });
        return organization;
    }

    @Transactional
    public Optional<OrganizationResponse> findForMember(UUID id, UUID accountId) {
        if (!access.checkPermission(id, accountId, "organization:read", false)) {
            return Optional.empty();
        }
        return organizations.findById(id)
                .map(organization -> new OrganizationResponse(organization.getId(),
                        organization.getName(), organization.getSlug(), organization.getStatus()));
    }

    @Transactional(readOnly = true)
    public List<OrganizationMembership> listForAccount(UUID accountId) {
        return jdbc.sql("""
                SELECT org.id, org.name, org.slug, member.id AS membership_id,
                    array_agg(DISTINCT permission.permission_code ORDER BY permission.permission_code) AS permissions
                FROM organization_memberships AS member
                JOIN users AS account ON account.id = member.user_id
                JOIN organizations AS org ON org.id = member.organization_id
                JOIN membership_roles AS grant_entry ON grant_entry.organization_id = org.id
                    AND grant_entry.membership_id = member.id
                JOIN role_permissions AS permission ON permission.role_id = grant_entry.role_id
                WHERE member.user_id = :account AND member.status = 'ACTIVE' AND org.status = 'ACTIVE'
                    AND account.status = 'ACTIVE'
                GROUP BY org.id, member.id
                HAVING bool_or(permission.permission_code = 'organization:read')
                ORDER BY lower(org.name), org.id
                """).param("account", accountId).query((row, index) -> new OrganizationMembership(
                        row.getObject("id", UUID.class), row.getString("name"), row.getString("slug"),
                        row.getObject("membership_id", UUID.class),
                        Arrays.asList((String[]) row.getArray("permissions").getArray()))).list();
    }

    record OrganizationMembership(UUID id, String name, String slug, UUID membershipId, List<String> permissions) {
    }

    static class InactiveCreatorException extends RuntimeException {
    }
}
