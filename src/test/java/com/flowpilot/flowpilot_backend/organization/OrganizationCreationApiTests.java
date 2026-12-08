package com.flowpilot.flowpilot_backend.organization;

import com.flowpilot.flowpilot_backend.DevApiTestSupport;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
@EnabledIfSystemProperty(named = "flowpilot.integration-tests", matches = "true")
@Transactional
class OrganizationCreationApiTests extends DevApiTestSupport {
    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void createsTheOrganizationAndActiveMembershipForTheSignedInUser() throws Exception {
        String email = "creator-" + UUID.randomUUID() + "@example.test";
        String password = "example password for tests";
        var registration = mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"%s","fullName":"Demo Creator","password":"%s"}
                                """.formatted(email, password)))
                .andExpect(status().isCreated()).andReturn().getResponse();
        UUID creatorId = UUID.fromString(JsonPath.read(registration.getContentAsString(), "$.id"));
        var login = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"%s","password":"%s"}
                                """.formatted(email, password)))
                .andExpect(status().isOk()).andReturn().getResponse();
        String token = JsonPath.read(login.getContentAsString(), "$.accessToken");
        String slug = "team-" + UUID.randomUUID();
        String body = """
                {"name":" Demo Team ","slug":"%s"}
                """.formatted(slug);

        var response = mvc.perform(post("/api/organizations").contentType(MediaType.APPLICATION_JSON)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token).content(body))
                .andExpect(status().isCreated())
                .andExpect(header().exists(HttpHeaders.LOCATION))
                .andExpect(jsonPath("$.name").value("Demo Team"))
                .andExpect(jsonPath("$.slug").value(slug))
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andReturn().getResponse();
        UUID organizationId = UUID.fromString(JsonPath.read(response.getContentAsString(), "$.id"));
        assertThat(response.getHeader(HttpHeaders.LOCATION)).isEqualTo("/api/organizations/" + organizationId);
        assertThat(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM organization_memberships
                    WHERE organization_id = ? AND user_id = ? AND status = 'ACTIVE' AND joined_at IS NOT NULL)
                """, Boolean.class, organizationId, creatorId)).isTrue();

        mvc.perform(post("/api/organizations").contentType(MediaType.APPLICATION_JSON)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token).content(body))
                .andExpect(status().isConflict());
    }

    @Test
    void rejectsAnonymousOrganizationCreation() throws Exception {
        mvc.perform(post("/api/organizations").contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Demo Team","slug":"demo-team"}
                                """))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void onlyTheCreatorCanManageTheMembershipLifecycle() throws Exception {
        String owner = registerAndSignIn("manager-" + UUID.randomUUID() + "@example.test");
        String memberEmail = "member-" + UUID.randomUUID() + "@example.test";
        String member = registerAndSignIn(memberEmail);
        var organization = mvc.perform(post("/api/organizations").contentType(MediaType.APPLICATION_JSON)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + owner)
                        .content("{\"name\":\"Team\",\"slug\":\"team-" + UUID.randomUUID() + "\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse();
        String listPath = organization.getHeader(HttpHeaders.LOCATION) + "/members";
        String invitation = "{\"email\":\"" + memberEmail + "\"}";
        var invited = mvc.perform(post(listPath).contentType(MediaType.APPLICATION_JSON)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + owner).content(invitation))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.status").value("INVITED"))
                .andReturn().getResponse();
        String membershipId = JsonPath.read(invited.getContentAsString(), "$.id");
        String membershipPath = listPath + "/" + membershipId;

        mvc.perform(get(listPath).header(HttpHeaders.AUTHORIZATION, "Bearer " + member))
                .andExpect(status().isNotFound());
        mvc.perform(patch(membershipPath).contentType(MediaType.APPLICATION_JSON)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + member).content("{\"status\":\"ACTIVE\"}"))
                .andExpect(status().isNotFound());
        mvc.perform(get(listPath + "?size=1").header(HttpHeaders.AUTHORIZATION, "Bearer " + owner))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.totalElements").value(2));
        for (String statusName : new String[]{"ACTIVE", "SUSPENDED", "REMOVED"}) {
            mvc.perform(patch(membershipPath).contentType(MediaType.APPLICATION_JSON)
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + owner)
                            .content("{\"status\":\"" + statusName + "\"}"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.status").value(statusName));
        }
        mvc.perform(post(listPath).contentType(MediaType.APPLICATION_JSON)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + owner).content(invitation))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.id").value(membershipId))
                .andExpect(jsonPath("$.status").value("INVITED"));
    }

    @Test
    void creatorCanManageTeamsAndActiveMembersCanListThem() throws Exception {
        String creator = "Bearer " + registerAndSignIn("team-owner-" + UUID.randomUUID() + "@example.test");
        String memberEmail = "team-reader-" + UUID.randomUUID() + "@example.test";
        String member = "Bearer " + registerAndSignIn(memberEmail);
        var organization = mvc.perform(post("/api/organizations").contentType(MediaType.APPLICATION_JSON)
                        .header(HttpHeaders.AUTHORIZATION, creator)
                        .content("{\"name\":\"Trial Org\",\"slug\":\"trial-" + UUID.randomUUID() + "\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse();
        String organizationPath = organization.getHeader(HttpHeaders.LOCATION);
        String teamsPath = organizationPath + "/teams";
        String teamBody = "{\"name\":\"Operations\",\"description\":\"Demo team\"}";
        var team = mvc.perform(post(teamsPath).contentType(MediaType.APPLICATION_JSON)
                        .header(HttpHeaders.AUTHORIZATION, creator).content(teamBody))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.name").value("Operations"))
                .andReturn().getResponse();
        mvc.perform(post(teamsPath).contentType(MediaType.APPLICATION_JSON)
                        .header(HttpHeaders.AUTHORIZATION, creator).content("{\"name\":\"operations\"}"))
                .andExpect(status().isConflict());

        String teamId = JsonPath.read(team.getContentAsString(), "$.id");
        mvc.perform(patch(teamsPath + "/" + teamId).contentType(MediaType.APPLICATION_JSON)
                        .header(HttpHeaders.AUTHORIZATION, creator).content("{\"name\":\"Support\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.name").value("Support"))
                .andExpect(jsonPath("$.description").value("Demo team"));
        mvc.perform(get(teamsPath).header(HttpHeaders.AUTHORIZATION, member))
                .andExpect(status().isNotFound());

        String membersPath = organizationPath + "/members";
        var invitation = mvc.perform(post(membersPath).contentType(MediaType.APPLICATION_JSON)
                        .header(HttpHeaders.AUTHORIZATION, creator).content("{\"email\":\"" + memberEmail + "\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse();
        String membershipId = JsonPath.read(invitation.getContentAsString(), "$.id");
        String userId = JsonPath.read(invitation.getContentAsString(), "$.userId");
        String teamMembersPath = teamsPath + "/" + teamId + "/members";
        String teamMemberBody = "{\"userId\":\"" + userId + "\"}";
        mvc.perform(post(teamMembersPath).contentType(MediaType.APPLICATION_JSON)
                        .header(HttpHeaders.AUTHORIZATION, creator).content(teamMemberBody))
                .andExpect(status().isNotFound());
        mvc.perform(patch(membersPath + "/" + membershipId).contentType(MediaType.APPLICATION_JSON)
                        .header(HttpHeaders.AUTHORIZATION, creator).content("{\"status\":\"ACTIVE\"}"))
                .andExpect(status().isOk());
        mvc.perform(get(teamsPath).header(HttpHeaders.AUTHORIZATION, member))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].id").value(teamId))
                .andExpect(jsonPath("$.totalElements").value(1));
        mvc.perform(post(teamsPath).contentType(MediaType.APPLICATION_JSON)
                        .header(HttpHeaders.AUTHORIZATION, member).content(teamBody))
                .andExpect(status().isForbidden());

        mvc.perform(post(teamMembersPath).contentType(MediaType.APPLICATION_JSON)
                        .header(HttpHeaders.AUTHORIZATION, creator).content(teamMemberBody))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.userId").value(userId));
        mvc.perform(post(teamMembersPath).contentType(MediaType.APPLICATION_JSON)
                        .header(HttpHeaders.AUTHORIZATION, creator).content(teamMemberBody))
                .andExpect(status().isConflict());
        mvc.perform(get(teamMembersPath).header(HttpHeaders.AUTHORIZATION, member))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].userId").value(userId));
        mvc.perform(delete(teamMembersPath + "/" + userId).header(HttpHeaders.AUTHORIZATION, member))
                .andExpect(status().isForbidden());
        String rolesPath = membersPath + "/" + membershipId + "/roles";
        String adminRole = rolesPath + "/ADMIN";
        mvc.perform(put(adminRole).header(HttpHeaders.AUTHORIZATION, member)).andExpect(status().isForbidden());
        mvc.perform(put(adminRole).header(HttpHeaders.AUTHORIZATION, creator)).andExpect(status().isNoContent());
        mvc.perform(put(adminRole).header(HttpHeaders.AUTHORIZATION, creator)).andExpect(status().isNoContent());
        mvc.perform(get(rolesPath).header(HttpHeaders.AUTHORIZATION, creator))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0]").value("ADMIN"))
                .andExpect(jsonPath("$[1]").value("MEMBER"));
        mvc.perform(put(rolesPath + "/MEMBER").header(HttpHeaders.AUTHORIZATION, member)).andExpect(status().isForbidden());
        mvc.perform(put(rolesPath + "/OWNER").header(HttpHeaders.AUTHORIZATION, creator)).andExpect(status().isBadRequest());
        mvc.perform(get(membersPath).header(HttpHeaders.AUTHORIZATION, member)).andExpect(status().isOk());
        mvc.perform(delete(teamMembersPath + "/" + userId).header(HttpHeaders.AUTHORIZATION, member))
                .andExpect(status().isNoContent());
        mvc.perform(delete(adminRole).header(HttpHeaders.AUTHORIZATION, creator)).andExpect(status().isNoContent());
        mvc.perform(delete(adminRole).header(HttpHeaders.AUTHORIZATION, creator)).andExpect(status().isNoContent());
        mvc.perform(get(membersPath).header(HttpHeaders.AUTHORIZATION, member)).andExpect(status().isForbidden());
        mvc.perform(post(teamMembersPath).contentType(MediaType.APPLICATION_JSON)
                        .header(HttpHeaders.AUTHORIZATION, creator).content(teamMemberBody))
                .andExpect(status().isCreated());
        mvc.perform(patch(membersPath + "/" + membershipId).contentType(MediaType.APPLICATION_JSON)
                        .header(HttpHeaders.AUTHORIZATION, creator).content("{\"status\":\"REMOVED\"}"))
                .andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM team_members WHERE team_id = ?", Long.class,
                UUID.fromString(teamId))).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM membership_roles WHERE membership_id = ?", Long.class,
                UUID.fromString(membershipId))).isZero();
    }

    private String registerAndSignIn(String email) throws Exception {
        String password = "example password for tests";
        mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"%s","fullName":"Demo Member","password":"%s"}
                                """.formatted(email, password)))
                .andExpect(status().isCreated());
        var response = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"%s","password":"%s"}
                                """.formatted(email, password)))
                .andExpect(status().isOk()).andReturn().getResponse();
        return JsonPath.read(response.getContentAsString(), "$.accessToken");
    }
}
