package com.flowpilot.flowpilot_backend.organization;

import com.flowpilot.flowpilot_backend.web.RequiresCurrentAccount;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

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

    static class InactiveCreatorException extends RuntimeException {
    }
}
