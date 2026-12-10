package com.flowpilot.flowpilot_backend.organization;

import com.flowpilot.flowpilot_backend.reporting.AuditLog;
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
class TeamService {
    private final JdbcClient jdbc;
    private final AuditLog audit;
    private final OrganizationAccess access;

    TeamService(JdbcClient jdbc, OrganizationAccess access, AuditLog audit) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.access = access;
    }

    @Transactional
    public TeamPage list(UUID organizationId, UUID accountId, int page, int size) {
        if (!access.checkPermission(organizationId, accountId, "team:read", false)) {
            throw new TeamNotFoundException("The organization could not be found.");
        }
        var items = jdbc.sql("""
                SELECT id, organization_id, name, description FROM teams WHERE organization_id = :org
                ORDER BY created_at DESC, id LIMIT :size OFFSET :offset
                """).param("org", organizationId).param("size", size).param("offset", (long) page * size)
                .query(TeamService::readTeam).list();
        long total = jdbc.sql("SELECT count(*) FROM teams WHERE organization_id = :org")
                .param("org", organizationId).query(Long.class).single();
        return new TeamPage(items, page, size, total, Math.ceilDiv(total, size));
    }

    @Transactional
    public Team create(UUID organizationId, UUID accountId, String name, String description) {
        requireCreator(organizationId, accountId);
        var changed = jdbc.sql("""
                INSERT INTO teams (id, organization_id, name, description) VALUES (:id, :org, :name, :description)
                ON CONFLICT (organization_id, lower(name)) DO NOTHING
                RETURNING id, organization_id, name, description
                """).param("id", UUID.randomUUID()).param("org", organizationId).param("name", name)
                .param("description", description).query(TeamService::readTeam).optional()
                .orElseThrow(DuplicateTeamNameException::new);
        audit.append(organizationId, accountId, "TEAM_CREATED", "TEAM", changed.id());
        return changed;
    }

    @Transactional
    public Team update(UUID organizationId, UUID accountId, UUID teamId, String name, String description) {
        requireCreator(organizationId, accountId);
        var existing = findTeam(organizationId, teamId);
        String updatedName = name == null ? existing.name() : name;
        String updatedDescription = description == null ? existing.description() : description;
        var changed = jdbc.sql("""
                UPDATE teams SET name = :name, description = :description, updated_at = CURRENT_TIMESTAMP
                WHERE id = :id AND organization_id = :org AND NOT EXISTS (
                    SELECT 1 FROM teams AS other WHERE other.organization_id = :org
                      AND other.id <> :id AND lower(other.name) = lower(:name)
                )
                RETURNING id, organization_id, name, description
                """).param("id", teamId).param("org", organizationId).param("name", updatedName)
                .param("description", updatedDescription).query(TeamService::readTeam).optional()
                .orElseThrow(DuplicateTeamNameException::new);
        audit.append(organizationId, accountId, "TEAM_UPDATED", "TEAM", changed.id());
        return changed;
    }

    @Transactional
    public TeamMemberPage listMembers(UUID organizationId, UUID accountId, UUID teamId, int page, int size) {
        if (!access.checkPermission(organizationId, accountId, "team:read", false)) {
            throw new TeamNotFoundException("The organization could not be found.");
        }
        findTeam(organizationId, teamId);
        String activeMembers = """
                FROM team_members AS tm
                JOIN organization_memberships AS membership
                  ON membership.organization_id = tm.organization_id AND membership.user_id = tm.user_id
                JOIN users AS account ON account.id = tm.user_id
                WHERE tm.organization_id = :org AND tm.team_id = :team
                  AND membership.status = 'ACTIVE' AND account.status = 'ACTIVE'
                """;
        var items = jdbc.sql("SELECT tm.user_id, tm.joined_at, account.full_name " + activeMembers
                        + " ORDER BY tm.joined_at DESC, tm.user_id LIMIT :size OFFSET :offset")
                .param("org", organizationId).param("team", teamId).param("size", size)
                .param("offset", (long) page * size).query((row, index) -> new ListedTeamMember(row.getObject("user_id", UUID.class),
                        row.getObject("joined_at", OffsetDateTime.class), row.getString("full_name"))).list();
        long total = jdbc.sql("SELECT count(*) " + activeMembers).param("org", organizationId)
                .param("team", teamId).query(Long.class).single();
        return new TeamMemberPage(items, page, size, total, Math.ceilDiv(total, size));
    }

    @Transactional
    public TeamMember addMember(UUID organizationId, UUID accountId, UUID teamId, UUID userId) {
        requireCreator(organizationId, accountId);
        findTeam(organizationId, teamId);
        jdbc.sql("""
                SELECT member.id FROM organization_memberships AS member JOIN users AS account ON account.id = member.user_id
                WHERE member.organization_id = :org AND member.user_id = :user
                  AND member.status = 'ACTIVE' AND account.status = 'ACTIVE'
                FOR SHARE OF member, account
                """).param("org", organizationId).param("user", userId).query(UUID.class).optional()
                .orElseThrow(() -> new TeamNotFoundException("An active organization member could not be found."));
        var changed = jdbc.sql("""
                INSERT INTO team_members (organization_id, team_id, user_id) VALUES (:org, :team, :user)
                ON CONFLICT (team_id, user_id) DO NOTHING RETURNING user_id, joined_at
                """).param("org", organizationId).param("team", teamId).param("user", userId)
                .query(TeamService::readTeamMember).optional().orElseThrow(DuplicateTeamMemberException::new);
        audit.append(organizationId, accountId, "TEAM_MEMBER_ADDED", "TEAM", teamId);
        return changed;
    }

    @Transactional
    public void removeMember(UUID organizationId, UUID accountId, UUID teamId, UUID userId) {
        requireCreator(organizationId, accountId);
        findTeam(organizationId, teamId);
        int removed = jdbc.sql("DELETE FROM team_members WHERE organization_id = :org AND team_id = :team AND user_id = :user")
                .param("org", organizationId).param("team", teamId).param("user", userId).update();
        if (removed > 0) {
            audit.append(organizationId, accountId, "TEAM_MEMBER_REMOVED", "TEAM", teamId);
        }
    }

    private Team findTeam(UUID organizationId, UUID teamId) {
        return jdbc.sql("""
                SELECT id, organization_id, name, description FROM teams WHERE id = :id AND organization_id = :org
                """).param("id", teamId).param("org", organizationId).query(TeamService::readTeam).optional()
                .orElseThrow(() -> new TeamNotFoundException("The team could not be found."));
    }

    private void requireCreator(UUID organizationId, UUID accountId) {
        if (!access.checkPermission(organizationId, accountId, "team:manage", true)) {
            throw new TeamNotFoundException("The organization could not be found.");
        }
    }

    private static Team readTeam(ResultSet row, int index) throws SQLException {
        return new Team(row.getObject("id", UUID.class), row.getObject("organization_id", UUID.class),
                row.getString("name"), row.getString("description"));
    }

    private static TeamMember readTeamMember(ResultSet row, int index) throws SQLException {
        return new TeamMember(row.getObject("user_id", UUID.class), row.getObject("joined_at", OffsetDateTime.class));
    }

    record Team(UUID id, UUID organizationId, String name, String description) {
    }

    record TeamPage(List<Team> items, int page, int size, long totalElements, long totalPages) {
    }

    record TeamMember(UUID userId, OffsetDateTime joinedAt) {
    }

    record ListedTeamMember(UUID userId, OffsetDateTime joinedAt, String fullName) {
    }

    record TeamMemberPage(List<ListedTeamMember> items, int page, int size, long totalElements, long totalPages) {
    }

    static class TeamNotFoundException extends RuntimeException {
        TeamNotFoundException(String message) {
            super(message);
        }
    }

    static class DuplicateTeamNameException extends RuntimeException {
    }

    static class DuplicateTeamMemberException extends RuntimeException {
    }
}
