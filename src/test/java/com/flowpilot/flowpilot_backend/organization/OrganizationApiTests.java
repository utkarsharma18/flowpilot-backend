package com.flowpilot.flowpilot_backend.organization;

import com.flowpilot.flowpilot_backend.DevApiTestSupport;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
@EnabledIfSystemProperty(named = "flowpilot.integration-tests", matches = "true")
@Transactional
class OrganizationApiTests extends DevApiTestSupport {
    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private MockMvc mvc;

    @Autowired
    private PasswordEncoder encoder;

    @Autowired
    private JwtDecoder jwtDecoder;

    @Autowired
    private OrganizationService organizations;

    private UUID callerId;
    private String bearer;

    @BeforeEach
    void signIn() throws Exception {
        String email = "reader-" + UUID.randomUUID() + "@example.test";
        String password = "example password for tests";
        callerId = UUID.randomUUID();
        jdbc.update("INSERT INTO users (id, email, password_hash, full_name) VALUES (?, ?, ?, ?)",
                callerId, email, encoder.encode(password), "Demo Reader");
        var login = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"%s","password":"%s"}
                                """.formatted(email, password)))
                .andExpect(status().isOk()).andReturn().getResponse();
        bearer = "Bearer " + JsonPath.read(login.getContentAsString(), "$.accessToken");
    }

    @Test
    void returnsAnOrganizationFromPostgres() throws Exception {
        UUID id = insertOrganization();
        insertMember(id, callerId, "ACTIVE", false);

        mvc.perform(get("/api/organizations/{id}", id).header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id.toString()))
                .andExpect(jsonPath("$.name").value("Demo Organization"))
                .andExpect(jsonPath("$.slug").value("api-test-" + id))
                .andExpect(jsonPath("$.status").value("ACTIVE"));
    }

    @Test
    void returnsProblemDetailForAnUnknownOrganization() throws Exception {
        mvc.perform(get("/api/organizations/{id}", UUID.randomUUID()).header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(404));
    }

    @Test
    void returnsProblemDetailForAnInvalidId() throws Exception {
        mvc.perform(get("/api/organizations/{id}", "not-a-uuid").header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(400));
    }

    @Test
    void rejectsCrossOrganizationReadsAndNestedWrites() throws Exception {
        UUID ownOrg = insertOrganization();
        insertMember(ownOrg, callerId, "ACTIVE", true);
        UUID otherOrg = insertOrganization();
        UUID otherUser = UUID.randomUUID();
        jdbc.update("INSERT INTO users (id, email, password_hash, full_name) VALUES (?, ?, ?, ?)",
                otherUser, otherUser + "@example.test", "test-placeholder", "Other Member");
        UUID otherMembership = insertMember(otherOrg, otherUser, "ACTIVE", true);
        UUID otherTeam = UUID.randomUUID();
        jdbc.update("INSERT INTO teams (id, organization_id, name) VALUES (?, ?, ?)", otherTeam, otherOrg, "Other Team");

        mvc.perform(get("/api/organizations/{id}", otherOrg).header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/organizations/{id}/teams", otherOrg).header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isNotFound());
        mvc.perform(patch("/api/organizations/{id}/teams/{teamId}", ownOrg, otherTeam)
                        .header(HttpHeaders.AUTHORIZATION, bearer).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Changed Team\"}"))
                .andExpect(status().isNotFound());
        mvc.perform(patch("/api/organizations/{id}/members/{membershipId}", ownOrg, otherMembership)
                        .header(HttpHeaders.AUTHORIZATION, bearer).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"SUSPENDED\"}"))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/organizations/{id}/members/{membershipId}/roles", ownOrg, otherMembership)
                        .header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isNotFound());
        mvc.perform(put("/api/organizations/{id}/members/{membershipId}/roles/ADMIN", ownOrg, otherMembership)
                        .header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isNotFound());
        mvc.perform(delete("/api/organizations/{id}/members/{membershipId}/roles/MEMBER", ownOrg, otherMembership)
                        .header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isNotFound());
    }

    @Test
    void adminPermissionIsLimitedToTheOrganizationThatGrantedIt() throws Exception {
        UUID adminOrg = insertOrganization();
        UUID adminMembership = insertMember(adminOrg, callerId, "ACTIVE", false);
        jdbc.update("""
                INSERT INTO membership_roles (organization_id, membership_id, role_id)
                SELECT organization_id, ?, id FROM roles WHERE organization_id = ? AND code = 'ADMIN'
                """, adminMembership, adminOrg);
        UUID memberOrg = insertOrganization();
        UUID basicMembership = insertMember(memberOrg, callerId, "ACTIVE", false);

        mvc.perform(get("/api/organizations/{id}/members", adminOrg).header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isOk());
        mvc.perform(get("/api/organizations/{id}/teams", memberOrg).header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isOk());
        mvc.perform(get("/api/organizations/{id}/members", memberOrg).header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isForbidden());
        mvc.perform(put("/api/organizations/{id}/members/{membershipId}/roles/ADMIN", memberOrg, basicMembership)
                        .header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isForbidden());
    }

    @Test
    void databaseRejectsARoleFromAnotherOrganization() {
        UUID organizationId = insertOrganization();
        UUID membershipId = insertMember(organizationId, callerId, "ACTIVE", false);
        UUID otherOrganization = insertOrganization();

        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO membership_roles (organization_id, membership_id, role_id)
                SELECT ?, ?, id FROM roles WHERE organization_id = ? AND code = 'ADMIN'
                """, organizationId, membershipId, otherOrganization))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void rejectsAValidTokenAfterTheMembershipIsSuspended() throws Exception {
        UUID id = insertOrganization();
        insertMember(id, callerId, "SUSPENDED", false);

        mvc.perform(get("/api/organizations/{id}", id).header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isNotFound());
    }

    @Test
    void directServiceCallsRequireTheAuthenticatedAccountId() {
        UUID organizationId = insertOrganization();
        UUID otherAccount = UUID.randomUUID();
        jdbc.update("INSERT INTO users (id, email, password_hash, full_name) VALUES (?, ?, ?, ?)",
                otherAccount, otherAccount + "@example.test", "test-placeholder", "Other Account");
        insertMember(organizationId, otherAccount, "ACTIVE", true);

        assertThatThrownBy(() -> organizations.findForMember(organizationId, otherAccount))
                .isInstanceOf(AuthenticationCredentialsNotFoundException.class);

        var jwt = jwtDecoder.decode(bearer.substring("Bearer ".length()));
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(new JwtAuthenticationToken(jwt, List.of()));
        SecurityContextHolder.setContext(context);
        try {
            assertThatThrownBy(() -> organizations.findForMember(organizationId, otherAccount))
                    .isInstanceOf(AccessDeniedException.class);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private UUID insertOrganization() {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO organizations (id, name, slug) VALUES (?, ?, ?)",
                id, "Demo Organization", "api-test-" + id);
        jdbc.update("CALL seed_organization_roles(?)", id);
        return id;
    }

    private UUID insertMember(UUID organizationId, UUID userId, String status, boolean creator) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO organization_memberships (id, organization_id, user_id, status, joined_at, is_creator)
                VALUES (?, ?, ?, ?, CURRENT_TIMESTAMP, ?)
                """, id, organizationId, userId, status, creator);
        jdbc.update("""
                INSERT INTO membership_roles (organization_id, membership_id, role_id)
                SELECT organization_id, ?, id FROM roles WHERE organization_id = ? AND code = ?
                """, id, organizationId, creator ? "OWNER" : "MEMBER");
        return id;
    }
}
