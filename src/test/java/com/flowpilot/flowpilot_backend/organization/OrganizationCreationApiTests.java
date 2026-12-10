package com.flowpilot.flowpilot_backend.organization;

import com.flowpilot.flowpilot_backend.DevApiTestSupport;
import com.flowpilot.flowpilot_backend.execution.DeadlineChecks;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.transaction.TestTransaction;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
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

    @Autowired
    private DeadlineChecks deadlineChecks;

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

        mvc.perform(get("/api/organizations")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/organizations").header(HttpHeaders.AUTHORIZATION, "Bearer " + owner))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].permissions[?(@ == 'role:assign')]").isNotEmpty());
        mvc.perform(get("/api/organizations").header(HttpHeaders.AUTHORIZATION, "Bearer " + member))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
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
            if ("ACTIVE".equals(statusName)) {
                mvc.perform(get("/api/organizations").header(HttpHeaders.AUTHORIZATION, "Bearer " + member))
                        .andExpect(status().isOk()).andExpect(jsonPath("$[0].membershipId").value(membershipId))
                        .andExpect(jsonPath("$[0].permissions[?(@ == 'team:read')]").isNotEmpty())
                        .andExpect(jsonPath("$[0].permissions[?(@ == 'team:manage')]").isEmpty());
            } else {
                mvc.perform(get("/api/organizations").header(HttpHeaders.AUTHORIZATION, "Bearer " + member))
                        .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
            }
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

    @Test
    void managesWorkflowDraftsWithinTheirOrganization() throws Exception {
        String owner = "Bearer " + registerAndSignIn("designer-" + UUID.randomUUID() + "@example.test");
        String outsider = "Bearer " + registerAndSignIn("outsider-" + UUID.randomUUID() + "@example.test");
        var organization = mvc.perform(post("/api/organizations").contentType(MediaType.APPLICATION_JSON)
                        .header(HttpHeaders.AUTHORIZATION, owner)
                        .content("{\"name\":\"Design Team\",\"slug\":\"design-" + UUID.randomUUID() + "\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse();
        String templatesPath = organization.getHeader(HttpHeaders.LOCATION) + "/workflow-templates";
        var created = mvc.perform(post(templatesPath).contentType(MediaType.APPLICATION_JSON)
                        .header(HttpHeaders.AUTHORIZATION, owner)
                        .content("{\"name\":\"Purchase Approval\",\"category\":\"Finance\"}"))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.status").value("DRAFT"))
                .andExpect(jsonPath("$.draftVersionId").isNotEmpty()).andReturn().getResponse();
        String templatePath = created.getHeader(HttpHeaders.LOCATION);
        String validationPath = templatePath + "/validate";
        mvc.perform(post(validationPath).header(HttpHeaders.AUTHORIZATION, outsider)).andExpect(status().isNotFound());
        mvc.perform(post(validationPath).header(HttpHeaders.AUTHORIZATION, owner))
                .andExpect(status().isOk()).andExpect(jsonPath("$.valid").value(false))
                .andExpect(jsonPath("$.issues[0].code").value("START_COUNT"));
        mvc.perform(get(templatesPath).header(HttpHeaders.AUTHORIZATION, owner))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(1));
        mvc.perform(get(templatePath).header(HttpHeaders.AUTHORIZATION, outsider)).andExpect(status().isNotFound());
        mvc.perform(delete(templatePath).header(HttpHeaders.AUTHORIZATION, outsider)).andExpect(status().isNotFound());
        mvc.perform(get(templatePath).header(HttpHeaders.AUTHORIZATION, owner))
                .andExpect(status().isOk()).andExpect(jsonPath("$.name").value("Purchase Approval"));
        mvc.perform(patch(templatePath).header(HttpHeaders.AUTHORIZATION, owner).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Purchase Review\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.name").value("Purchase Review"))
                .andExpect(jsonPath("$.category").value("Finance"));

        String nodesPath = templatePath + "/nodes";
        UUID organizationId = UUID.fromString(organization.getHeader(HttpHeaders.LOCATION)
                .substring("/api/organizations/".length()));
        UUID ownerId = jdbc.queryForObject("SELECT user_id FROM organization_memberships WHERE organization_id = ? AND is_creator",
                UUID.class, organizationId);
        String nodeBody = """
                {"nodeKey":"review","nodeType":"TASK","name":"Review","positionX":12.5,
                 "config":{"instructions":"Review the request","dueInHours":24,"assignee":{"type":"USER","id":"%s"}}}
                """.formatted(ownerId);
        var node = mvc.perform(post(nodesPath).header(HttpHeaders.AUTHORIZATION, owner)
                        .contentType(MediaType.APPLICATION_JSON).content(nodeBody))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.config.assignee.id").value(ownerId.toString()))
                .andReturn().getResponse();
        String nodePath = node.getHeader(HttpHeaders.LOCATION);
        mvc.perform(post(nodesPath).header(HttpHeaders.AUTHORIZATION, owner)
                        .contentType(MediaType.APPLICATION_JSON).content(nodeBody)).andExpect(status().isConflict());
        mvc.perform(get(nodesPath).header(HttpHeaders.AUTHORIZATION, owner))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(1));
        mvc.perform(get(nodePath).header(HttpHeaders.AUTHORIZATION, outsider)).andExpect(status().isNotFound());
        mvc.perform(patch(nodePath).header(HttpHeaders.AUTHORIZATION, owner).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Finance Review\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.name").value("Finance Review"))
                .andExpect(jsonPath("$.positionX").value(12.5));
        mvc.perform(get(nodePath).header(HttpHeaders.AUTHORIZATION, owner))
                .andExpect(status().isOk()).andExpect(jsonPath("$.config.instructions").value("Review the request"));
        mvc.perform(patch(nodePath).header(HttpHeaders.AUTHORIZATION, owner).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"config\":{\"dueInHours\":1.5}}"))
                .andExpect(status().isBadRequest());

        UUID teamId = UUID.randomUUID();
        UUID foreignOrg = UUID.randomUUID();
        UUID foreignTeam = UUID.randomUUID();
        jdbc.update("INSERT INTO organizations (id, name, slug) VALUES (?, ?, ?)",
                foreignOrg, "Foreign Org", "foreign-" + foreignOrg);
        jdbc.update("INSERT INTO teams (id, organization_id, name) VALUES (?, ?, ?), (?, ?, ?)",
                teamId, organizationId, "Finance", foreignTeam, foreignOrg, "Foreign Finance");
        String approval = """
                {"nodeType":"APPROVAL","config":{"approver":{"type":"TEAM","id":"%s"},"requireComment":true}}
                """;
        mvc.perform(patch(nodePath).header(HttpHeaders.AUTHORIZATION, owner).contentType(MediaType.APPLICATION_JSON)
                        .content(approval.formatted(foreignTeam)))
                .andExpect(status().isBadRequest());
        mvc.perform(patch(nodePath).header(HttpHeaders.AUTHORIZATION, owner).contentType(MediaType.APPLICATION_JSON)
                        .content(approval.formatted(teamId)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.nodeType").value("APPROVAL"))
                .andExpect(jsonPath("$.config.approver.id").value(teamId.toString()))
                .andExpect(jsonPath("$.config.requireComment").value(true));

        var target = mvc.perform(post(nodesPath).header(HttpHeaders.AUTHORIZATION, owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"nodeKey\":\"done\",\"nodeType\":\"END\",\"name\":\"Done\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse();
        String sourceId = JsonPath.read(node.getContentAsString(), "$.id");
        String targetId = JsonPath.read(target.getContentAsString(), "$.id");
        String edgesPath = templatePath + "/edges";
        String edgeBody = """
                {"edgeKey":"finish","sourceNodeId":"%s","targetNodeId":"%s","label":"Done","condition":{"result":"ok"}}
                """.formatted(sourceId, targetId);
        mvc.perform(post(edgesPath).header(HttpHeaders.AUTHORIZATION, owner).contentType(MediaType.APPLICATION_JSON)
                        .content(edgeBody.replace(targetId, UUID.randomUUID().toString())))
                .andExpect(status().isNotFound());
        var edge = mvc.perform(post(edgesPath).header(HttpHeaders.AUTHORIZATION, owner)
                        .contentType(MediaType.APPLICATION_JSON).content(edgeBody))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.condition.result").value("ok"))
                .andReturn().getResponse();
        String edgePath = edge.getHeader(HttpHeaders.LOCATION);
        mvc.perform(post(edgesPath).header(HttpHeaders.AUTHORIZATION, owner).contentType(MediaType.APPLICATION_JSON)
                        .content(edgeBody)).andExpect(status().isConflict());
        mvc.perform(get(edgesPath).header(HttpHeaders.AUTHORIZATION, owner))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(1));
        mvc.perform(get(edgePath).header(HttpHeaders.AUTHORIZATION, outsider)).andExpect(status().isNotFound());
        mvc.perform(put(edgePath).header(HttpHeaders.AUTHORIZATION, owner).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sourceNodeId\":\"" + sourceId + "\",\"targetNodeId\":\"" + targetId + "\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.edgeKey").value("finish"));
        mvc.perform(get(edgePath).header(HttpHeaders.AUTHORIZATION, owner))
                .andExpect(status().isOk()).andExpect(jsonPath("$.condition").doesNotExist());
        mvc.perform(delete(nodePath).header(HttpHeaders.AUTHORIZATION, owner)).andExpect(status().isConflict());
        mvc.perform(delete(edgePath).header(HttpHeaders.AUTHORIZATION, owner)).andExpect(status().isNoContent());
        mvc.perform(get(edgePath).header(HttpHeaders.AUTHORIZATION, owner)).andExpect(status().isNotFound());
        mvc.perform(delete(nodePath).header(HttpHeaders.AUTHORIZATION, owner)).andExpect(status().isNoContent());
        mvc.perform(get(nodePath).header(HttpHeaders.AUTHORIZATION, owner)).andExpect(status().isNotFound());

        var start = mvc.perform(post(nodesPath).header(HttpHeaders.AUTHORIZATION, owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"nodeKey\":\"start\",\"nodeType\":\"START\",\"name\":\"Start\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse();
        String startId = JsonPath.read(start.getContentAsString(), "$.id");
        mvc.perform(post(edgesPath).header(HttpHeaders.AUTHORIZATION, owner).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"edgeKey":"finish","sourceNodeId":"%s","targetNodeId":"%s"}
                                """.formatted(startId, targetId)))
                .andExpect(status().isCreated());
        mvc.perform(post(validationPath).header(HttpHeaders.AUTHORIZATION, owner))
                .andExpect(status().isOk()).andExpect(jsonPath("$.valid").value(true))
                .andExpect(jsonPath("$.issues").isEmpty());

        mvc.perform(delete(templatePath).header(HttpHeaders.AUTHORIZATION, owner)).andExpect(status().isNoContent());
        mvc.perform(get(templatePath).header(HttpHeaders.AUTHORIZATION, owner)).andExpect(status().isNotFound());
    }

    @Test
    void publishesAValidatedSnapshotAndCopiesItIntoAnIndependentDraft() throws Exception {
        String owner = "Bearer " + registerAndSignIn("publisher-" + UUID.randomUUID() + "@example.test");
        String outsider = "Bearer " + registerAndSignIn("other-" + UUID.randomUUID() + "@example.test");
        var organization = mvc.perform(post("/api/organizations").contentType(MediaType.APPLICATION_JSON)
                        .header(HttpHeaders.AUTHORIZATION, owner)
                        .content("{\"name\":\"Publish Org\",\"slug\":\"pub-" + UUID.randomUUID() + "\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse();
        var created = mvc.perform(post(organization.getHeader(HttpHeaders.LOCATION) + "/workflow-templates")
                        .header(HttpHeaders.AUTHORIZATION, owner).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Original Name\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse();
        String template = created.getHeader(HttpHeaders.LOCATION);
        String initialVersion = JsonPath.read(created.getContentAsString(), "$.draftVersionId");
        mvc.perform(post(template + "/publish").header(HttpHeaders.AUTHORIZATION, outsider)).andExpect(status().isNotFound());
        mvc.perform(post(template + "/publish").header(HttpHeaders.AUTHORIZATION, owner))
                .andExpect(status().is(422)).andExpect(jsonPath("$.issues[0].code").value("START_COUNT"));
        mvc.perform(get(template).header(HttpHeaders.AUTHORIZATION, owner))
                .andExpect(status().isOk()).andExpect(jsonPath("$.draftVersionId").value(initialVersion));

        String oldStart = createPublicationNode(template, owner, "start", "START");
        String oldEnd = createPublicationNode(template, owner, "end", "END");
        mvc.perform(post(template + "/edges").header(HttpHeaders.AUTHORIZATION, owner)
                        .contentType(MediaType.APPLICATION_JSON).content("""
                                {"edgeKey":"finish","sourceNodeId":"%s","targetNodeId":"%s"}
                                """.formatted(oldStart, oldEnd)))
                .andExpect(status().isCreated());

        mvc.perform(post(template + "/publish").header(HttpHeaders.AUTHORIZATION, owner))
                .andExpect(status().isOk()).andExpect(jsonPath("$.version.id").value(initialVersion))
                .andExpect(jsonPath("$.version.status").value("PUBLISHED"))
                .andExpect(jsonPath("$.version.publishedBy").isNotEmpty())
                .andExpect(jsonPath("$.definition.edges[0].sourceNodeId").value(oldStart));
        mvc.perform(post(template + "/publish").header(HttpHeaders.AUTHORIZATION, owner)).andExpect(status().isConflict());
        mvc.perform(delete(template).header(HttpHeaders.AUTHORIZATION, owner)).andExpect(status().isConflict());
        mvc.perform(get(template + "/versions/" + initialVersion).header(HttpHeaders.AUTHORIZATION, outsider))
                .andExpect(status().isNotFound());

        mvc.perform(post(template + "/versions/draft").header(HttpHeaders.AUTHORIZATION, owner))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.version.versionNumber").value(2))
                .andExpect(jsonPath("$.version.status").value("DRAFT"));
        mvc.perform(post(template + "/versions/draft").header(HttpHeaders.AUTHORIZATION, owner))
                .andExpect(status().isConflict());
        var copiedNodes = mvc.perform(get(template + "/nodes").header(HttpHeaders.AUTHORIZATION, owner))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[1].nodeKey").value("start"))
                .andReturn().getResponse();
        String copiedStart = JsonPath.read(copiedNodes.getContentAsString(), "$.items[1].id");
        assertThat(copiedStart).isNotEqualTo(oldStart);
        mvc.perform(get(template + "/edges").header(HttpHeaders.AUTHORIZATION, owner))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].sourceNodeId").value(copiedStart));
        mvc.perform(patch(template + "/nodes/" + oldStart).header(HttpHeaders.AUTHORIZATION, owner)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Rewrite published node\"}"))
                .andExpect(status().isNotFound());
        mvc.perform(patch(template).header(HttpHeaders.AUTHORIZATION, owner).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Revised Name\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("PUBLISHED"));
        mvc.perform(post(template + "/publish").header(HttpHeaders.AUTHORIZATION, owner))
                .andExpect(status().isOk()).andExpect(jsonPath("$.version.versionNumber").value(2))
                .andExpect(jsonPath("$.definition.name").value("Revised Name"));
        mvc.perform(get(template + "/versions/" + initialVersion).header(HttpHeaders.AUTHORIZATION, owner))
                .andExpect(status().isOk()).andExpect(jsonPath("$.definition.name").value("Original Name"))
                .andExpect(jsonPath("$.definition.edges[0].sourceNodeId").value(oldStart));
        mvc.perform(get(template + "/versions").header(HttpHeaders.AUTHORIZATION, owner))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.items[0].versionNumber").value(2));
    }

    @Test
    void runsOnePublishedVersionThroughUserAndTeamTasksToCompletion() throws Exception {
        String owner = "Bearer " + registerAndSignIn("runner-" + UUID.randomUUID() + "@example.test");
        String workerEmail = "worker-" + UUID.randomUUID() + "@example.test";
        String worker = "Bearer " + registerAndSignIn(workerEmail);
        String outsider = "Bearer " + registerAndSignIn("outsider-" + UUID.randomUUID() + "@example.test");
        var org = mvc.perform(post("/api/organizations").header(HttpHeaders.AUTHORIZATION, owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Execution Org\",\"slug\":\"run-" + UUID.randomUUID() + "\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse();
        String orgPath = org.getHeader(HttpHeaders.LOCATION);
        UUID orgId = UUID.fromString(orgPath.substring("/api/organizations/".length()));
        UUID ownerId = jdbc.queryForObject("SELECT user_id FROM organization_memberships WHERE organization_id = ? AND is_creator",
                UUID.class, orgId);
        var invited = mvc.perform(post(orgPath + "/members").header(HttpHeaders.AUTHORIZATION, owner)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"email\":\"" + workerEmail + "\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse();
        String membershipId = JsonPath.read(invited.getContentAsString(), "$.id");
        String workerId = JsonPath.read(invited.getContentAsString(), "$.userId");
        mvc.perform(patch(orgPath + "/members/" + membershipId).header(HttpHeaders.AUTHORIZATION, owner)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"ACTIVE\"}"))
                .andExpect(status().isOk());
        var team = mvc.perform(post(orgPath + "/teams").header(HttpHeaders.AUTHORIZATION, owner)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Operations\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse();
        String teamId = JsonPath.read(team.getContentAsString(), "$.id");
        mvc.perform(post(orgPath + "/teams/" + teamId + "/members").header(HttpHeaders.AUTHORIZATION, owner)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"userId\":\"" + workerId + "\"}"))
                .andExpect(status().isCreated());
        var templateResponse = mvc.perform(post(orgPath + "/workflow-templates").header(HttpHeaders.AUTHORIZATION, owner)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Sequential Flow\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse();
        String template = templateResponse.getHeader(HttpHeaders.LOCATION);
        String templateId = JsonPath.read(templateResponse.getContentAsString(), "$.id");
        String versionId = JsonPath.read(templateResponse.getContentAsString(), "$.draftVersionId");
        String instances = orgPath + "/workflow-instances";
        String launch = "{\"templateId\":\"" + templateId + "\",\"input\":{\"request\":\"sample\"}}";
        mvc.perform(post(instances).header(HttpHeaders.AUTHORIZATION, owner).contentType(MediaType.APPLICATION_JSON)
                        .content(launch)).andExpect(status().isNotFound());

        String start = createPublicationNode(template, owner, "start", "START");
        String personal = createExecutionTask(template, owner, "review", "USER", ownerId.toString());
        String shared = createExecutionTask(template, owner, "fulfill", "TEAM", teamId);
        mvc.perform(patch(template + "/nodes/" + shared).header(HttpHeaders.AUTHORIZATION, owner)
                        .contentType(MediaType.APPLICATION_JSON).content("""
                                {"config":{"assignee":{"type":"TEAM","id":"%s"},"dueInHours":24,
                                "reminderBeforeHours":2,"escalation":{"role":"OWNER","afterOverdueHours":0}}}
                                """.formatted(teamId))).andExpect(status().isOk());
        String end = createPublicationNode(template, owner, "done", "END");
        connectExecutionNodes(template, owner, "first", start, personal);
        connectExecutionNodes(template, owner, "second", personal, shared);
        connectExecutionNodes(template, owner, "last", shared, end);
        mvc.perform(post(template + "/publish").header(HttpHeaders.AUTHORIZATION, owner)).andExpect(status().isOk());

        mvc.perform(get(orgPath + "/workflow-launch-options").header(HttpHeaders.AUTHORIZATION, worker))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].templateId").value(templateId))
                .andExpect(jsonPath("$[0].versionId").value(versionId));
        mvc.perform(get(orgPath + "/workflow-launch-options").header(HttpHeaders.AUTHORIZATION, outsider))
                .andExpect(status().isNotFound());
        var instance = mvc.perform(post(instances).header(HttpHeaders.AUTHORIZATION, worker)
                        .header("Idempotency-Key", "initial-launch").contentType(MediaType.APPLICATION_JSON).content(launch))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.status").value("RUNNING"))
                .andExpect(jsonPath("$.currentNodeKey").value("review"))
                .andExpect(jsonPath("$.templateName").value("Sequential Flow"))
                .andExpect(jsonPath("$.versionNumber").value(1))
                .andExpect(jsonPath("$.templateVersionId").value(versionId)).andReturn().getResponse();
        String instancePath = instance.getHeader(HttpHeaders.LOCATION);
        UUID instanceId = UUID.fromString(JsonPath.read(instance.getContentAsString(), "$.id"));
        mvc.perform(post(instances).header(HttpHeaders.AUTHORIZATION, worker).header("Idempotency-Key", "initial-launch")
                        .contentType(MediaType.APPLICATION_JSON).content(launch))
                .andExpect(status().isCreated()).andExpect(header().string(HttpHeaders.LOCATION, instancePath))
                .andExpect(jsonPath("$.id").value(instanceId.toString()));
        mvc.perform(post(instances).header(HttpHeaders.AUTHORIZATION, worker).header("Idempotency-Key", "initial-launch")
                        .contentType(MediaType.APPLICATION_JSON).content(launch.replace("sample", "changed")))
                .andExpect(status().isConflict());
        mvc.perform(post(instances).header(HttpHeaders.AUTHORIZATION, worker).header("Idempotency-Key", "invalid key")
                        .contentType(MediaType.APPLICATION_JSON).content(launch))
                .andExpect(status().isBadRequest());
        mvc.perform(get(instancePath).header(HttpHeaders.AUTHORIZATION, outsider)).andExpect(status().isNotFound());
        mvc.perform(get(instancePath + "/definition").header(HttpHeaders.AUTHORIZATION, outsider))
                .andExpect(status().isNotFound());
        mvc.perform(get(instancePath + "/definition").header(HttpHeaders.AUTHORIZATION, worker))
                .andExpect(status().isOk()).andExpect(jsonPath("$.name").value("Sequential Flow"))
                .andExpect(jsonPath("$.nodes.length()").value(4));
        mvc.perform(get(instances).header(HttpHeaders.AUTHORIZATION, worker))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(1));

        mvc.perform(get(orgPath + "/analytics/assignees").header(HttpHeaders.AUTHORIZATION, owner))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].openTasks").value(1))
                .andExpect(jsonPath("$.items[0].kind").value("USER"));
        mvc.perform(get(orgPath + "/analytics/overview").header(HttpHeaders.AUTHORIZATION, worker))
                .andExpect(status().isForbidden());
        mvc.perform(get(orgPath + "/audit").header(HttpHeaders.AUTHORIZATION, outsider))
                .andExpect(status().isNotFound());
        var myTasks = mvc.perform(get(orgPath + "/tasks/my").header(HttpHeaders.AUTHORIZATION, owner))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].dueAt").isNotEmpty())
                .andExpect(jsonPath("$.items[0].assigneeUserId").value(ownerId.toString())).andReturn().getResponse();
        String taskPath = orgPath + "/tasks/" + JsonPath.read(myTasks.getContentAsString(), "$.items[0].id");
        mvc.perform(post(taskPath + "/complete").header(HttpHeaders.AUTHORIZATION, worker)).andExpect(status().isNotFound());
        mvc.perform(post(taskPath + "/start").header(HttpHeaders.AUTHORIZATION, owner))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("IN_PROGRESS"));
        String output = "{\"output\":{\"reviewed\":true}}";
        for (int attempt = 0; attempt < 2; attempt++) {
            mvc.perform(post(taskPath + "/complete").header(HttpHeaders.AUTHORIZATION, owner)
                            .header("Idempotency-Key", "review").contentType(MediaType.APPLICATION_JSON).content(output))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("COMPLETED"));
        }
        mvc.perform(post(taskPath + "/complete").header(HttpHeaders.AUTHORIZATION, owner)).andExpect(status().isConflict());
        mvc.perform(get(instancePath).header(HttpHeaders.AUTHORIZATION, worker))
                .andExpect(status().isOk()).andExpect(jsonPath("$.currentNodeKey").value("fulfill"));

        var teamTasks = mvc.perform(get(orgPath + "/tasks/my").header(HttpHeaders.AUTHORIZATION, worker))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].assigneeTeamId").value(teamId))
                .andReturn().getResponse();
        String teamTask = orgPath + "/tasks/" + JsonPath.read(teamTasks.getContentAsString(), "$.items[0].id");
        mvc.perform(post(teamTask + "/claim").header(HttpHeaders.AUTHORIZATION, owner)).andExpect(status().isNotFound());
        mvc.perform(post(teamTask + "/complete").header(HttpHeaders.AUTHORIZATION, worker)).andExpect(status().isConflict());
        mvc.perform(post(teamTask + "/claim").header(HttpHeaders.AUTHORIZATION, worker))
                .andExpect(status().isOk()).andExpect(jsonPath("$.assigneeUserId").value(workerId));
        mvc.perform(get(orgPath + "/tasks/my?size=1").header(HttpHeaders.AUTHORIZATION, worker))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.items[0].assigneeUserId").value(workerId))
                .andExpect(jsonPath("$.items[0].assigneeTeamId").value(teamId));

        mvc.perform(post(template + "/versions/draft").header(HttpHeaders.AUTHORIZATION, owner)).andExpect(status().isCreated());
        mvc.perform(post(template + "/publish").header(HttpHeaders.AUTHORIZATION, owner))
                .andExpect(status().isOk()).andExpect(jsonPath("$.version.versionNumber").value(2));
        mvc.perform(post(teamTask + "/complete").header(HttpHeaders.AUTHORIZATION, worker))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("COMPLETED"));
        mvc.perform(get(instancePath).header(HttpHeaders.AUTHORIZATION, worker))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("COMPLETED"))
                .andExpect(jsonPath("$.finishedAt").isNotEmpty()).andExpect(jsonPath("$.templateVersionId").value(versionId))
                .andExpect(jsonPath("$.currentNodeId").value(end));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM execution_tokens WHERE instance_id = ? AND finished_at IS NULL",
                Long.class, instanceId)).isZero();
        assertThat(jdbc.queryForObject("SELECT input_json ->> 'request' FROM workflow_instances WHERE id = ?",
                String.class, instanceId)).isEqualTo("sample");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM tasks WHERE instance_id = ? AND output_json ->> 'reviewed' = 'true'",
                Long.class, instanceId)).isEqualTo(1L);
        mvc.perform(get(instancePath + "/history").header(HttpHeaders.AUTHORIZATION, outsider))
                .andExpect(status().isNotFound());
        mvc.perform(get(instancePath + "/history").header(HttpHeaders.AUTHORIZATION, worker))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(12))
                .andExpect(jsonPath("$.items[0].eventType").value("WORKFLOW_STARTED"))
                .andExpect(jsonPath("$.items[0].actorId").value(workerId))
                .andExpect(jsonPath("$.items[5].eventType").value("TASK_COMPLETED"))
                .andExpect(jsonPath("$.items[11].eventType").value("WORKFLOW_COMPLETED"));

        mvc.perform(get(orgPath + "/analytics/workflows/" + templateId).header(HttpHeaders.AUTHORIZATION, owner))
                .andExpect(status().isOk()).andExpect(jsonPath("$.runs.completed").value(1))
                .andExpect(jsonPath("$.runs.successRate").value(1.0)).andExpect(jsonPath("$.runs.rejectionRate").value(0.0))
                .andExpect(jsonPath("$.tasks.completed").value(2)).andExpect(jsonPath("$.tasks.slaCompliance").value(1.0));
        mvc.perform(get(orgPath + "/analytics/bottlenecks").header(HttpHeaders.AUTHORIZATION, owner))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
        mvc.perform(get(orgPath + "/analytics/bottlenecks/" + personal + "/tasks").header(HttpHeaders.AUTHORIZATION, owner))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].instanceId").value(instanceId.toString()));
        mvc.perform(get(orgPath + "/analytics/overview").param("from", "2025-01-01T00:00:00Z")
                        .param("to", "2025-01-02T00:00:00Z").header(HttpHeaders.AUTHORIZATION, owner))
                .andExpect(status().isOk()).andExpect(jsonPath("$.runs.completed").value(0));
        mvc.perform(get(orgPath + "/audit").param("search", "version published").param("resourceId", templateId)
                        .header(HttpHeaders.AUTHORIZATION, owner))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[0].eventType").value("WORKFLOW_VERSION_PUBLISHED"));

        var secondRun = mvc.perform(post(instances).header(HttpHeaders.AUTHORIZATION, owner)
                        .contentType(MediaType.APPLICATION_JSON).content(launch))
                .andExpect(status().isCreated()).andReturn().getResponse();
        String secondPath = secondRun.getHeader(HttpHeaders.LOCATION);
        UUID secondId = UUID.fromString(JsonPath.read(secondRun.getContentAsString(), "$.id"));
        UUID reviewTask = jdbc.queryForObject("SELECT id FROM tasks WHERE instance_id = ?", UUID.class, secondId);
        String reviewPath = orgPath + "/tasks/" + reviewTask;
        mvc.perform(post(reviewPath + "/comments").header(HttpHeaders.AUTHORIZATION, worker)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"body\":\"Hidden task\"}"))
                .andExpect(status().isNotFound());
        mvc.perform(post(reviewPath + "/comments").header(HttpHeaders.AUTHORIZATION, owner)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"body\":\"Review notes\"}"))
                .andExpect(status().isNoContent());
        mvc.perform(get(orgPath + "/audit").param("search", "comment added").param("resourceId", reviewTask.toString())
                        .header(HttpHeaders.AUTHORIZATION, owner))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].eventType").value("TASK_COMMENT_ADDED"));
        var report = new MockMultipartFile("file", "report.txt", "text/plain", "Review evidence".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        mvc.perform(multipart(reviewPath + "/attachments").file(report).header(HttpHeaders.AUTHORIZATION, owner))
                .andExpect(status().isNoContent());
        mvc.perform(multipart(reviewPath + "/attachments")
                        .file(new MockMultipartFile("file", "wrong.pdf", "application/pdf", new byte[]{1, 2, 3}))
                        .header(HttpHeaders.AUTHORIZATION, owner))
                .andExpect(status().isUnsupportedMediaType());
        mvc.perform(put(reviewPath + "/assignment").header(HttpHeaders.AUTHORIZATION, worker)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"userId\":\"" + workerId + "\"}"))
                .andExpect(status().isForbidden());
        mvc.perform(put(reviewPath + "/assignment").header(HttpHeaders.AUTHORIZATION, owner)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"userId\":\"" + workerId + "\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.assigneeUserId").value(workerId));
        mvc.perform(get(reviewPath + "/comments").header(HttpHeaders.AUTHORIZATION, worker))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].body").value("Review notes"));
        var files = mvc.perform(get(reviewPath + "/attachments").header(HttpHeaders.AUTHORIZATION, worker))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(1)).andReturn().getResponse();
        String attachmentId = JsonPath.read(files.getContentAsString(), "$.items[0].id");
        mvc.perform(get(reviewPath + "/attachments/" + attachmentId).header(HttpHeaders.AUTHORIZATION, outsider))
                .andExpect(status().isNotFound());
        mvc.perform(get(reviewPath + "/attachments/" + attachmentId).header(HttpHeaders.AUTHORIZATION, worker))
                .andExpect(status().isOk()).andExpect(content().bytes(report.getBytes()));
        mvc.perform(post(reviewPath + "/complete").header(HttpHeaders.AUTHORIZATION, owner)).andExpect(status().isNotFound());
        mvc.perform(put(reviewPath + "/assignment").header(HttpHeaders.AUTHORIZATION, owner)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"userId\":\"" + ownerId + "\"}"))
                .andExpect(status().isOk());
        mvc.perform(get(reviewPath + "/assignment-history").header(HttpHeaders.AUTHORIZATION, owner))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(3))
                .andExpect(jsonPath("$.items[0].kind").value("REASSIGNED"))
                .andExpect(jsonPath("$.items[0].previousUserId").value(workerId));
        mvc.perform(get(reviewPath + "/attachments/" + attachmentId).header(HttpHeaders.AUTHORIZATION, worker))
                .andExpect(status().isNotFound());
        mvc.perform(post(orgPath + "/tasks/" + reviewTask + "/complete").header(HttpHeaders.AUTHORIZATION, owner))
                .andExpect(status().isOk());
        UUID slaTask = jdbc.queryForObject("""
                SELECT id FROM tasks WHERE instance_id = ? AND status = 'ASSIGNED'
                """, UUID.class, secondId);
        assertThat(jdbc.queryForObject("""
                SELECT EXTRACT(EPOCH FROM due_at - reminder_at)::integer FROM tasks WHERE id = ?
                """, Integer.class, slaTask)).isEqualTo(7200);
        jdbc.update("UPDATE tasks SET reminder_at = CURRENT_TIMESTAMP WHERE id = ?", slaTask);
        deadlineChecks.check();
        deadlineChecks.check();
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM workflow_execution_events WHERE task_id = ? AND event_type = 'TASK_DEADLINE_REMINDER'
                """, Long.class, slaTask)).isEqualTo(1L);
        jdbc.update("""
                UPDATE tasks SET due_at = CURRENT_TIMESTAMP, escalation_at = CURRENT_TIMESTAMP WHERE id = ?
                """, slaTask);
        mvc.perform(get(orgPath + "/sla/tasks?filter=OVERDUE").header(HttpHeaders.AUTHORIZATION, owner))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].overdue").value(true));
        mvc.perform(get(orgPath + "/sla/tasks").header(HttpHeaders.AUTHORIZATION, worker))
                .andExpect(status().isForbidden());
        deadlineChecks.check();
        deadlineChecks.check();
        mvc.perform(get(orgPath + "/sla/tasks?filter=ESCALATED").header(HttpHeaders.AUTHORIZATION, owner))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].escalationRole").value("OWNER"))
                .andExpect(jsonPath("$.items[0].escalatedAt").isNotEmpty());
        assertThat(jdbc.queryForList("""
                SELECT event_type FROM workflow_execution_events WHERE task_id = ? AND actor_id IS NULL ORDER BY id
                """, String.class, slaTask)).containsExactly("TASK_DEADLINE_REMINDER", "TASK_OVERDUE", "TASK_ESCALATED");
        mvc.perform(get(orgPath + "/audit").param("search", "system").param("resourceId", secondId.toString())
                        .header(HttpHeaders.AUTHORIZATION, owner))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(3))
                .andExpect(jsonPath("$.items[0].actorName").value("System"));
        assertThat(jdbc.queryForList("""
                SELECT n.kind FROM notifications AS n JOIN workflow_execution_events AS event ON event.id = n.event_id
                WHERE event.task_id = ? AND n.recipient_id = ? ORDER BY n.id
                """, String.class, slaTask, UUID.fromString(workerId)))
                .containsExactly("TASK_ASSIGNED", "TASK_DEADLINE_REMINDER", "TASK_OVERDUE");
        String inbox = orgPath + "/notifications";
        var delivery = mvc.perform(get(inbox + "?unread=true").header(HttpHeaders.AUTHORIZATION, worker))
                .andExpect(status().isOk()).andExpect(jsonPath("$.unreadCount").value(5))
                .andExpect(jsonPath("$.items[0].kind").value("TASK_OVERDUE"))
                .andReturn().getResponse();
        Number notificationId = JsonPath.read(delivery.getContentAsString(), "$.items[0].id");
        String readPath = inbox + "/" + notificationId + "/read";
        mvc.perform(put(readPath).header(HttpHeaders.AUTHORIZATION, owner).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"read\":true}")).andExpect(status().isNotFound());
        for (boolean read : new boolean[]{true, true, false}) {
            mvc.perform(put(readPath).header(HttpHeaders.AUTHORIZATION, worker).contentType(MediaType.APPLICATION_JSON)
                            .content("{\"read\":" + read + "}")).andExpect(status().isNoContent());
            mvc.perform(get(inbox + "?unread=true").header(HttpHeaders.AUTHORIZATION, worker))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.unreadCount").value(read ? 4 : 5));
        }
        mvc.perform(get(inbox).header(HttpHeaders.AUTHORIZATION, owner))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].kind").value("TASK_ESCALATED"));
        mvc.perform(get(inbox).header(HttpHeaders.AUTHORIZATION, outsider)).andExpect(status().isNotFound());
        mvc.perform(post(secondPath + "/cancel").header(HttpHeaders.AUTHORIZATION, worker))
                .andExpect(status().isForbidden());
        for (int attempt = 0; attempt < 2; attempt++) {
            mvc.perform(post(secondPath + "/cancel").header(HttpHeaders.AUTHORIZATION, owner)
                            .header("Idempotency-Key", "cancel-run"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CANCELLED"));
        }
        UUID cancelledTask = jdbc.queryForObject("""
                SELECT id FROM tasks WHERE instance_id = ? AND status = 'CANCELLED' AND assignee_user_id IS NULL
                """, UUID.class, secondId);
        mvc.perform(post(orgPath + "/tasks/" + cancelledTask + "/claim").header(HttpHeaders.AUTHORIZATION, worker))
                .andExpect(status().isConflict());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM execution_tokens WHERE instance_id = ? AND finished_at IS NULL",
                Long.class, secondId)).isZero();

        jdbc.update("UPDATE users SET status = 'SUSPENDED' WHERE id = ?", ownerId);
        var failed = mvc.perform(post(instances).header(HttpHeaders.AUTHORIZATION, worker)
                        .contentType(MediaType.APPLICATION_JSON).content(launch))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.status").value("FAILED"))
                .andExpect(jsonPath("$.failureReason").value("The task's assigned user is no longer active."))
                .andExpect(jsonPath("$.finishedAt").isNotEmpty()).andReturn().getResponse();
        mvc.perform(get(failed.getHeader(HttpHeaders.LOCATION) + "/history").header(HttpHeaders.AUTHORIZATION, worker))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[3].eventType").value("WORKFLOW_FAILED"));
    }

    @Test
    void concurrentRequestsReplayOneStartAndCommitOnlyOneCompletion() throws Exception {
        String owner = "Bearer " + registerAndSignIn("race-" + UUID.randomUUID() + "@example.test");
        var organization = mvc.perform(post("/api/organizations").header(HttpHeaders.AUTHORIZATION, owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Concurrency Test\",\"slug\":\"race-" + UUID.randomUUID() + "\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse();
        String orgPath = organization.getHeader(HttpHeaders.LOCATION);
        UUID org = UUID.fromString(JsonPath.read(organization.getContentAsString(), "$.id"));
        UUID actor = jdbc.queryForObject("SELECT user_id FROM organization_memberships WHERE organization_id = ?",
                UUID.class, org);
        var definition = mvc.perform(post(orgPath + "/workflow-templates").header(HttpHeaders.AUTHORIZATION, owner)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Concurrent completion\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse();
        String templatePath = definition.getHeader(HttpHeaders.LOCATION);
        UUID template = UUID.fromString(JsonPath.read(definition.getContentAsString(), "$.id"));
        UUID version = UUID.fromString(JsonPath.read(definition.getContentAsString(), "$.draftVersionId"));
        UUID taskNode = UUID.fromString(createExecutionTask(templatePath, owner, "review", "USER", actor.toString()));
        String end = createPublicationNode(templatePath, owner, "end", "END");
        connectExecutionNodes(templatePath, owner, "finish", taskNode.toString(), end);

        // Seed an active run directly so the draft fixture remains deletable after the race.
        UUID instance = UUID.randomUUID();
        UUID token = UUID.randomUUID();
        UUID task = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO workflow_instances (id, organization_id, template_id, template_version_id, started_by)
                VALUES (?, ?, ?, ?, ?)
                """, instance, org, template, version, actor);
        jdbc.update("""
                INSERT INTO execution_tokens (id, organization_id, instance_id, template_version_id, current_node_id)
                VALUES (?, ?, ?, ?, ?)
                """, token, org, instance, version, taskNode);
        jdbc.update("""
                INSERT INTO tasks (id, organization_id, instance_id, template_version_id, token_id, node_id, assignee_user_id)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """, task, org, instance, version, token, taskNode, actor);
        TestTransaction.flagForCommit();
        TestTransaction.end();

        String taskPath = orgPath + "/tasks/" + task;
        try {
            mvc.perform(post(taskPath + "/claim").header(HttpHeaders.AUTHORIZATION, owner)
                            .header("Idempotency-Key", "start"))
                    .andExpect(status().isConflict());
            assertThat(race(
                    post(taskPath + "/start").header(HttpHeaders.AUTHORIZATION, owner).header("Idempotency-Key", "start"),
                    post(taskPath + "/start").header(HttpHeaders.AUTHORIZATION, owner).header("Idempotency-Key", "start")))
                    .containsExactly(200, 200);
            assertThat(race(post(taskPath + "/complete").header(HttpHeaders.AUTHORIZATION, owner),
                    post(taskPath + "/complete").header(HttpHeaders.AUTHORIZATION, owner)))
                    .containsExactlyInAnyOrder(200, 409);
            assertThat(jdbc.queryForList("""
                    SELECT event_type FROM workflow_execution_events WHERE instance_id = ? ORDER BY id
                    """, String.class, instance)).containsExactly(
                    "TASK_STARTED", "TASK_COMPLETED", "NODE_ENTERED", "WORKFLOW_COMPLETED");
            assertThat(jdbc.queryForObject("SELECT revision FROM workflow_instances WHERE id = ?", Long.class, instance))
                    .isEqualTo(2L);
        } finally {
            TestTransaction.start();
            for (String table : List.of("workflow_command_receipts", "notifications", "workflow_execution_events", "task_assignment_history", "tasks",
                    "execution_tokens", "workflow_instances")) {
                jdbc.update("DELETE FROM " + table + " WHERE organization_id = ?", org);
            }
            jdbc.update("DELETE FROM workflow_edges WHERE template_version_id = ?", version);
            jdbc.update("DELETE FROM workflow_nodes WHERE template_version_id = ?", version);
            jdbc.update("DELETE FROM workflow_template_versions WHERE id = ?", version);
            jdbc.update("DELETE FROM workflow_templates WHERE id = ?", template);
            jdbc.update("DELETE FROM membership_roles WHERE organization_id = ?", org);
            jdbc.update("DELETE FROM role_permissions WHERE role_id IN (SELECT id FROM roles WHERE organization_id = ?)", org);
            jdbc.update("DELETE FROM roles WHERE organization_id = ?", org);
            jdbc.update("DELETE FROM organization_memberships WHERE organization_id = ?", org);
            jdbc.update("DELETE FROM organizations WHERE id = ?", org);
            jdbc.update("DELETE FROM users WHERE id = ?", actor);
            TestTransaction.flagForCommit();
            TestTransaction.end();
        }
    }

    private List<Integer> race(MockHttpServletRequestBuilder first, MockHttpServletRequestBuilder second) throws Exception {
        var gate = new CyclicBarrier(2);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var attempts = List.of(first, second).stream().map(request -> executor.submit(() -> {
                gate.await(10, TimeUnit.SECONDS);
                return mvc.perform(request).andReturn().getResponse().getStatus();
            })).toList();
            return List.of(attempts.getFirst().get(20, TimeUnit.SECONDS), attempts.getLast().get(20, TimeUnit.SECONDS));
        }
    }

    @Test
    void followsDecisionBranchesAndRecordsApprovalOrRejection() throws Exception {
        String owner = "Bearer " + registerAndSignIn("approver-" + UUID.randomUUID() + "@example.test");
        var org = mvc.perform(post("/api/organizations").header(HttpHeaders.AUTHORIZATION, owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Approvals Org\",\"slug\":\"approval-" + UUID.randomUUID() + "\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse();
        String orgPath = org.getHeader(HttpHeaders.LOCATION);
        UUID orgId = UUID.fromString(orgPath.substring("/api/organizations/".length()));
        UUID ownerId = jdbc.queryForObject("SELECT user_id FROM organization_memberships WHERE organization_id = ? AND is_creator",
                UUID.class, orgId);
        var created = mvc.perform(post(orgPath + "/workflow-templates").header(HttpHeaders.AUTHORIZATION, owner)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Conditional Approval\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse();
        String template = created.getHeader(HttpHeaders.LOCATION);
        String templateId = JsonPath.read(created.getContentAsString(), "$.id");
        String start = createPublicationNode(template, owner, "start", "START");
        String task = createExecutionTask(template, owner, "prepare-request", "USER", ownerId.toString());
        String decision = insertRuntimeNode(template, owner, """
                {"nodeKey":"check","nodeType":"DECISION","name":"Check amount",
                 "config":{"field":"tasks.prepare-request.amount","operator":"GREATER_THAN","value":500}}
                """);
        String approval = insertRuntimeNode(template, owner, """
                {"nodeKey":"approve","nodeType":"APPROVAL","name":"Review request",
                 "config":{"approver":{"type":"USER","id":"%s"},"requireComment":true}}
                """.formatted(ownerId));
        String done = createPublicationNode(template, owner, "done", "END");
        String declined = insertRuntimeNode(template, owner, """
                {"nodeKey":"declined","nodeType":"END","name":"Declined","config":{"outcome":"REJECTED"}}
                """);
        connectExecutionNodes(template, owner, "begin", start, task);
        connectExecutionNodes(template, owner, "evaluate", task, decision);
        connectBranch(template, owner, "high", decision, approval, "TRUE");
        connectBranch(template, owner, "low", decision, done, "FALSE");
        connectBranch(template, owner, "yes", approval, done, "APPROVED");
        connectBranch(template, owner, "no", approval, declined, "REJECTED");
        mvc.perform(post(template + "/publish").header(HttpHeaders.AUTHORIZATION, owner)).andExpect(status().isOk());

        for (String action : java.util.List.of("approve", "reject", "skip")) {
            var running = mvc.perform(post(orgPath + "/workflow-instances").header(HttpHeaders.AUTHORIZATION, owner)
                            .contentType(MediaType.APPLICATION_JSON).content("{\"templateId\":\"" + templateId + "\"}"))
                    .andExpect(status().isCreated()).andReturn().getResponse();
            String instancePath = running.getHeader(HttpHeaders.LOCATION);
            UUID instanceId = UUID.fromString(JsonPath.read(running.getContentAsString(), "$.id"));
            String taskPath = orgPath + "/tasks/" + taskForNode(instanceId, task);
            if (action.equals("skip")) {
                jdbc.update("UPDATE execution_tokens SET current_node_id = ? WHERE instance_id = ?",
                        UUID.fromString(start), instanceId);
                mvc.perform(post(taskPath + "/complete").header(HttpHeaders.AUTHORIZATION, owner))
                        .andExpect(status().isConflict());
                mvc.perform(get(taskPath).header(HttpHeaders.AUTHORIZATION, owner))
                        .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ASSIGNED"));
                jdbc.update("UPDATE execution_tokens SET current_node_id = ? WHERE instance_id = ?",
                        UUID.fromString(task), instanceId);
            }
            mvc.perform(post(taskPath + "/approve").header(HttpHeaders.AUTHORIZATION, owner))
                    .andExpect(status().isConflict());
            mvc.perform(post(taskPath + "/complete").header(HttpHeaders.AUTHORIZATION, owner)
                            .contentType(MediaType.APPLICATION_JSON).content(action.equals("skip")
                                    ? "{\"output\":{\"amount\":500}}" : "{\"output\":{\"amount\":501}}"))
                    .andExpect(status().isOk());
            if (!action.equals("skip")) {
                String approvalPath = orgPath + "/tasks/" + taskForNode(instanceId, approval);
                mvc.perform(get(orgPath + "/notifications").header(HttpHeaders.AUTHORIZATION, owner))
                        .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].kind").value("APPROVAL_REQUIRED"));
                mvc.perform(get(approvalPath).header(HttpHeaders.AUTHORIZATION, owner))
                        .andExpect(status().isOk()).andExpect(jsonPath("$.nodeType").value("APPROVAL"))
                        .andExpect(jsonPath("$.requiresComment").value(true));
                mvc.perform(post(approvalPath + "/complete").header(HttpHeaders.AUTHORIZATION, owner))
                        .andExpect(status().isConflict());
                mvc.perform(post(approvalPath + "/" + action).header(HttpHeaders.AUTHORIZATION, owner))
                        .andExpect(status().isBadRequest());
                mvc.perform(post(approvalPath + "/" + action).header(HttpHeaders.AUTHORIZATION, owner)
                                .contentType(MediaType.APPLICATION_JSON).content("{\"comment\":\"Reviewed\"}"))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.approvalOutcome").value(action.equals("approve") ? "APPROVED" : "REJECTED"))
                        .andExpect(jsonPath("$.decisionComment").value("Reviewed"));
                mvc.perform(post(approvalPath + "/" + action).header(HttpHeaders.AUTHORIZATION, owner)
                                .contentType(MediaType.APPLICATION_JSON).content("{\"comment\":\"Retry\"}"))
                        .andExpect(status().isConflict());
            }
            mvc.perform(get(instancePath).header(HttpHeaders.AUTHORIZATION, owner)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value(action.equals("reject") ? "REJECTED" : "COMPLETED"));
            assertThat(jdbc.queryForObject("SELECT count(*) FROM tasks WHERE instance_id = ?", Long.class, instanceId))
                    .isEqualTo(action.equals("skip") ? 1L : 2L);
        }
    }

    @Test
    void synchronizesNestedParallelBranchesBeforeEvaluatingTheirOutputs() throws Exception {
        String owner = "Bearer " + registerAndSignIn("parallel-" + UUID.randomUUID() + "@example.test");
        var org = mvc.perform(post("/api/organizations").header(HttpHeaders.AUTHORIZATION, owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Parallel Org\",\"slug\":\"parallel-" + UUID.randomUUID() + "\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse();
        String orgPath = org.getHeader(HttpHeaders.LOCATION);
        UUID orgId = UUID.fromString(JsonPath.read(org.getContentAsString(), "$.id"));
        UUID actor = jdbc.queryForObject("SELECT user_id FROM organization_memberships WHERE organization_id = ?",
                UUID.class, orgId);
        var definition = mvc.perform(post(orgPath + "/workflow-templates").header(HttpHeaders.AUTHORIZATION, owner)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Parallel review\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse();
        String template = definition.getHeader(HttpHeaders.LOCATION);
        String templateId = JsonPath.read(definition.getContentAsString(), "$.id");

        String start = createPublicationNode(template, owner, "start", "START");
        String outerSplit = insertRuntimeNode(template, owner, """
                {"nodeKey":"outer-split","nodeType":"PARALLEL_SPLIT","name":"Outer split","config":{"joinNodeKey":"outer-join"}}
                """);
        String innerSplit = insertRuntimeNode(template, owner, """
                {"nodeKey":"inner-split","nodeType":"PARALLEL_SPLIT","name":"Inner split","config":{"joinNodeKey":"inner-join"}}
                """);
        String outerTask = createExecutionTask(template, owner, "outer-task", "USER", actor.toString());
        String innerTask = createExecutionTask(template, owner, "inner-task", "USER", actor.toString());
        String innerJoin = createPublicationNode(template, owner, "inner-join", "PARALLEL_JOIN");
        String outerJoin = createPublicationNode(template, owner, "outer-join", "PARALLEL_JOIN");
        String decision = insertRuntimeNode(template, owner, """
                {"nodeKey":"check","nodeType":"DECISION","name":"Verify result",
                 "config":{"field":"tasks.inner-task.approved","operator":"EQUALS","value":true}}
                """);
        String success = createPublicationNode(template, owner, "success", "END");
        String reject = insertRuntimeNode(template, owner, """
                {"nodeKey":"rejected","nodeType":"END","name":"Rejected","config":{"outcome":"REJECTED"}}
                """);
        connectExecutionNodes(template, owner, "start", start, outerSplit);
        connectExecutionNodes(template, owner, "outer-task", outerSplit, outerTask);
        connectExecutionNodes(template, owner, "nested", outerSplit, innerSplit);
        connectExecutionNodes(template, owner, "instant", innerSplit, innerJoin);
        connectExecutionNodes(template, owner, "inner-task", innerSplit, innerTask);
        connectExecutionNodes(template, owner, "inner-arrival", innerTask, innerJoin);
        connectExecutionNodes(template, owner, "outer-arrival", outerTask, outerJoin);
        connectExecutionNodes(template, owner, "nested-arrival", innerJoin, outerJoin);
        connectExecutionNodes(template, owner, "verify", outerJoin, decision);
        connectBranch(template, owner, "yes", decision, success, "TRUE");
        connectBranch(template, owner, "no", decision, reject, "FALSE");
        mvc.perform(post(template + "/publish").header(HttpHeaders.AUTHORIZATION, owner)).andExpect(status().isOk());

        String instances = orgPath + "/workflow-instances";
        String launch = "{\"templateId\":\"" + templateId + "\"}";
        var run = mvc.perform(post(instances).header(HttpHeaders.AUTHORIZATION, owner)
                        .contentType(MediaType.APPLICATION_JSON).content(launch))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.currentNodeId").isEmpty())
                .andExpect(jsonPath("$.activeTokens.length()").value(3))
                .andExpect(jsonPath("$.activeTokens[0].nodeKey").value("inner-join"))
                .andExpect(jsonPath("$.activeTokens[0].waitingAtJoin").value(true))
                .andReturn().getResponse();
        UUID instance = UUID.fromString(JsonPath.read(run.getContentAsString(), "$.id"));
        String runPath = run.getHeader(HttpHeaders.LOCATION);
        mvc.perform(get(instances).header(HttpHeaders.AUTHORIZATION, owner))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(1));
        String outer = orgPath + "/tasks/" + taskForNode(instance, outerTask) + "/complete";
        String inner = orgPath + "/tasks/" + taskForNode(instance, innerTask) + "/complete";
        mvc.perform(post(outer).header(HttpHeaders.AUTHORIZATION, owner)).andExpect(status().isOk());
        mvc.perform(get(runPath).header(HttpHeaders.AUTHORIZATION, owner))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("RUNNING"))
                .andExpect(jsonPath("$.activeTokens[2].nodeKey").value("outer-join"));
        mvc.perform(post(inner).header(HttpHeaders.AUTHORIZATION, owner).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"output\":{\"approved\":true}}")).andExpect(status().isOk());
        mvc.perform(post(inner).header(HttpHeaders.AUTHORIZATION, owner)).andExpect(status().isConflict());
        mvc.perform(get(runPath).header(HttpHeaders.AUTHORIZATION, owner))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("COMPLETED"))
                .andExpect(jsonPath("$.currentNodeKey").value("success")).andExpect(jsonPath("$.activeTokens").isEmpty());
        assertThat(jdbc.queryForList("""
                SELECT node.node_key FROM workflow_execution_events AS event JOIN workflow_nodes AS node ON node.id = event.node_id
                WHERE instance_id = ? AND event_type = 'PARALLEL_JOIN_RELEASED' ORDER BY event.id
                """, String.class, instance)).containsExactly("inner-join", "outer-join");

        var second = mvc.perform(post(instances).header(HttpHeaders.AUTHORIZATION, owner)
                        .contentType(MediaType.APPLICATION_JSON).content(launch))
                .andExpect(status().isCreated()).andReturn().getResponse();
        UUID secondId = UUID.fromString(JsonPath.read(second.getContentAsString(), "$.id"));
        mvc.perform(post(second.getHeader(HttpHeaders.LOCATION) + "/cancel").header(HttpHeaders.AUTHORIZATION, owner))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CANCELLED"))
                .andExpect(jsonPath("$.activeTokens").isEmpty());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM tasks WHERE instance_id = ? AND status = 'CANCELLED'",
                Long.class, secondId)).isEqualTo(2L);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM execution_tokens WHERE instance_id = ? AND finished_at IS NULL",
                Long.class, secondId)).isZero();
    }

    private UUID taskForNode(UUID instance, String node) {
        return jdbc.queryForObject("SELECT id FROM tasks WHERE instance_id = ? AND node_id = ?",
                UUID.class, instance, UUID.fromString(node));
    }

    private String insertRuntimeNode(String template, String owner, String body) throws Exception {
        var response = mvc.perform(post(template + "/nodes").header(HttpHeaders.AUTHORIZATION, owner)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated()).andReturn().getResponse();
        return JsonPath.read(response.getContentAsString(), "$.id");
    }

    private void connectBranch(String template, String owner, String key, String from, String to, String outcome) throws Exception {
        mvc.perform(post(template + "/edges").header(HttpHeaders.AUTHORIZATION, owner)
                        .contentType(MediaType.APPLICATION_JSON).content("""
                                {"edgeKey":"%s","sourceNodeId":"%s","targetNodeId":"%s","condition":{"outcome":"%s"}}
                                """.formatted(key, from, to, outcome)))
                .andExpect(status().isCreated());
    }

    private String createExecutionTask(String template, String owner, String key, String assigneeType, String assignee) throws Exception {
        var response = mvc.perform(post(template + "/nodes").header(HttpHeaders.AUTHORIZATION, owner)
                        .contentType(MediaType.APPLICATION_JSON).content("""
                                {"nodeKey":"%s","nodeType":"TASK","name":"%s",
                                 "config":{"dueInHours":24,"assignee":{"type":"%s","id":"%s"}}}
                                """.formatted(key, key, assigneeType, assignee)))
                .andExpect(status().isCreated()).andReturn().getResponse();
        return JsonPath.read(response.getContentAsString(), "$.id");
    }

    private void connectExecutionNodes(String template, String owner, String key, String source, String target) throws Exception {
        mvc.perform(post(template + "/edges").header(HttpHeaders.AUTHORIZATION, owner)
                        .contentType(MediaType.APPLICATION_JSON).content("""
                                {"edgeKey":"%s","sourceNodeId":"%s","targetNodeId":"%s"}
                                """.formatted(key, source, target)))
                .andExpect(status().isCreated());
    }

    private String createPublicationNode(String template, String owner, String key, String type) throws Exception {
        var response = mvc.perform(post(template + "/nodes").header(HttpHeaders.AUTHORIZATION, owner)
                        .contentType(MediaType.APPLICATION_JSON).content("""
                                {"nodeKey":"%s","nodeType":"%s","name":"%s"}
                                """.formatted(key, type, key)))
                .andExpect(status().isCreated()).andReturn().getResponse();
        return JsonPath.read(response.getContentAsString(), "$.id");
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
