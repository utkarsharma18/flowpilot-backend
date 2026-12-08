package com.flowpilot.flowpilot_backend.organization;

import com.flowpilot.flowpilot_backend.web.RequiresCurrentAccount;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

@Service
@RequiresCurrentAccount
class MembershipService {
    private final JdbcClient jdbc;
    private final OrganizationAccess access;

    MembershipService(JdbcClient jdbc, OrganizationAccess access) {
        this.jdbc = jdbc;
        this.access = access;
    }

    @Transactional
    public MembershipPage list(UUID organizationId, UUID accountId, int page, int size) {
        lockManagedOrganization(organizationId, accountId);
        var items = jdbc.sql("""
                SELECT id, user_id, status, joined_at, is_creator FROM organization_memberships
                WHERE organization_id = :organizationId ORDER BY created_at DESC, id
                LIMIT :size OFFSET :offset
                """).param("organizationId", organizationId).param("size", size)
                .param("offset", (long) page * size).query(MembershipService::readMembership).list();
        long total = jdbc.sql("SELECT count(*) FROM organization_memberships WHERE organization_id = :organizationId")
                .param("organizationId", organizationId).query(Long.class).single();
        return new MembershipPage(items, page, size, total, Math.ceilDiv(total, size));
    }

    @Transactional
    public Membership invite(UUID organizationId, UUID accountId, String email) {
        lockManagedOrganization(organizationId, accountId);
        UUID userId = jdbc.sql("SELECT id FROM users WHERE lower(email) = lower(:email) AND status = 'ACTIVE'")
                .param("email", email).query(UUID.class).optional()
                .orElseThrow(() -> new MembershipException(Failure.NOT_FOUND, "An active account could not be found."));
        return jdbc.sql("""
                INSERT INTO organization_memberships (id, organization_id, user_id, status)
                VALUES (:id, :organizationId, :userId, 'INVITED')
                ON CONFLICT (organization_id, user_id) DO UPDATE
                SET status = 'INVITED', updated_at = CURRENT_TIMESTAMP
                WHERE organization_memberships.status = 'REMOVED'
                RETURNING id, user_id, status, joined_at, is_creator
                """).param("id", UUID.randomUUID()).param("organizationId", organizationId)
                .param("userId", userId).query(MembershipService::readMembership).optional()
                .orElseThrow(() -> new MembershipException(Failure.CONFLICT, "The user already has a membership."));
    }

    @Transactional
    public Membership changeStatus(UUID organizationId, UUID accountId, UUID membershipId, Status target) {
        lockManagedOrganization(organizationId, accountId);
        Membership current = findMembership(organizationId, membershipId);
        if (current.status() == target) {
            return current;
        }
        if (current.creator() || !current.status().canChangeTo(target)) {
            throw new MembershipException(Failure.CONFLICT, "This membership cannot change to the requested status.");
        }
        if (target == Status.ACTIVE) {
            jdbc.sql("SELECT id FROM users WHERE id = :id AND status = 'ACTIVE' FOR SHARE")
                    .param("id", current.userId()).query(UUID.class).optional()
                    .orElseThrow(() -> new MembershipException(Failure.CONFLICT, "The account must be active."));
            if (current.status() == Status.INVITED) {
                access.grantBuiltInRole(organizationId, membershipId, "MEMBER");
            }
        }
        if (target == Status.REMOVED) {
            jdbc.sql("DELETE FROM team_members WHERE organization_id = :organizationId AND user_id = :userId")
                    .param("organizationId", organizationId).param("userId", current.userId()).update();
            jdbc.sql("DELETE FROM membership_roles WHERE organization_id = :org AND membership_id = :member")
                    .param("org", organizationId).param("member", membershipId).update();
        }
        return jdbc.sql("""
                UPDATE organization_memberships
                SET status = :status, updated_at = CURRENT_TIMESTAMP,
                    joined_at = CASE WHEN :status = 'ACTIVE' THEN COALESCE(joined_at, CURRENT_TIMESTAMP) ELSE joined_at END
                WHERE organization_id = :organizationId AND id = :membershipId
                RETURNING id, user_id, status, joined_at, is_creator
                """).param("status", target.name()).param("organizationId", organizationId)
                .param("membershipId", membershipId).query(MembershipService::readMembership).single();
    }

    @Transactional
    public List<String> listRoles(UUID organizationId, UUID accountId, UUID membershipId) {
        requireRolePermission(organizationId, accountId, false);
        findMembership(organizationId, membershipId);
        return jdbc.sql("""
                SELECT role.code FROM membership_roles AS granted JOIN roles AS role ON role.id = granted.role_id
                WHERE granted.organization_id = :org AND granted.membership_id = :member ORDER BY role.code
                """).param("org", organizationId).param("member", membershipId).query(String.class).list();
    }

    @Transactional
    public void grantRole(UUID organizationId, UUID accountId, UUID membershipId, AssignableRole role) {
        requireRolePermission(organizationId, accountId, true);
        Membership member = findEditableRoleTarget(organizationId, membershipId);
        if (member.status() != Status.ACTIVE) {
            throw new MembershipException(Failure.CONFLICT, "Only active memberships can receive roles.");
        }
        access.grantBuiltInRole(organizationId, membershipId, role.name());
    }

    @Transactional
    public void revokeRole(UUID organizationId, UUID accountId, UUID membershipId, AssignableRole role) {
        requireRolePermission(organizationId, accountId, true);
        findEditableRoleTarget(organizationId, membershipId);
        jdbc.sql("""
                DELETE FROM membership_roles AS granted USING roles AS role
                WHERE granted.organization_id = :org AND granted.membership_id = :member
                  AND role.id = granted.role_id AND role.organization_id = :org AND role.code = :role
                """).param("org", organizationId).param("member", membershipId).param("role", role.name()).update();
    }

    private Membership findMembership(UUID organizationId, UUID membershipId) {
        return jdbc.sql("""
                SELECT id, user_id, status, joined_at, is_creator FROM organization_memberships
                WHERE organization_id = :organizationId AND id = :membershipId
                """).param("organizationId", organizationId).param("membershipId", membershipId)
                .query(MembershipService::readMembership).optional()
                .orElseThrow(() -> new MembershipException(Failure.NOT_FOUND, "The membership could not be found."));
    }

    private Membership findEditableRoleTarget(UUID organizationId, UUID membershipId) {
        Membership member = findMembership(organizationId, membershipId);
        if (member.creator()) {
            throw new MembershipException(Failure.CONFLICT, "The owner's role assignments are protected.");
        }
        return member;
    }

    private void requireRolePermission(UUID organizationId, UUID accountId, boolean writeLock) {
        if (!access.checkPermission(organizationId, accountId, "role:assign", writeLock)) {
            throw new MembershipException(Failure.NOT_FOUND, "The organization could not be found.");
        }
    }

    enum AssignableRole { ADMIN, MEMBER }

    private void lockManagedOrganization(UUID organizationId, UUID accountId) {
        if (!access.checkPermission(organizationId, accountId, "membership:manage", true)) {
            throw new MembershipException(Failure.NOT_FOUND, "The organization could not be found.");
        }
    }

    private static Membership readMembership(ResultSet row, int index) throws SQLException {
        return new Membership(row.getObject("id", UUID.class), row.getObject("user_id", UUID.class),
                Status.valueOf(row.getString("status")), row.getObject("joined_at", OffsetDateTime.class),
                row.getBoolean("is_creator"));
    }

    enum Status {
        INVITED, ACTIVE, SUSPENDED, REMOVED;

        boolean canChangeTo(Status target) {
            return switch (this) {
                case INVITED, SUSPENDED -> target == ACTIVE || target == REMOVED;
                case ACTIVE -> target == SUSPENDED || target == REMOVED;
                case REMOVED -> false;
            };
        }
    }

    record Membership(UUID id, UUID userId, Status status, OffsetDateTime joinedAt, boolean creator) {
    }

    record MembershipPage(List<Membership> items, int page, int size, long totalElements, long totalPages) {
    }

    enum Failure { NOT_FOUND, CONFLICT }

    static class MembershipException extends RuntimeException {
        private final Failure failure;

        MembershipException(Failure failure, String message) {
            super(message);
            this.failure = failure;
        }

        Failure failure() {
            return failure;
        }
    }
}
