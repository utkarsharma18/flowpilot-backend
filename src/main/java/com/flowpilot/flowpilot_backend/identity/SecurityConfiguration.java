package com.flowpilot.flowpilot_backend.identity;

import jakarta.servlet.DispatcherType;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;

@Configuration(proxyBeanMethods = false)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class SecurityConfiguration {
    @Bean
    SecurityFilterChain apiSecurity(HttpSecurity http, Environment environment) throws Exception {
        boolean development = environment.matchesProfiles("dev & !prod");
        var paths = PathPatternRequestMatcher.withDefaults();
        var registration = paths.matcher(HttpMethod.POST, "/api/auth/register");
        var login = paths.matcher(HttpMethod.POST, "/api/auth/login");
        var refresh = paths.matcher(HttpMethod.POST, "/api/auth/refresh");
        var logout = paths.matcher(HttpMethod.POST, "/api/auth/logout");
        var createOrganization = paths.matcher(HttpMethod.POST, "/api/organizations");
        String members = "/api/organizations/{organizationId}/members";
        var inviteMember = paths.matcher(HttpMethod.POST, members);
        var changeMembership = paths.matcher(HttpMethod.PATCH, members + "/{membershipId}");
        String memberRoles = members + "/{membershipId}/roles";
        var grantRole = paths.matcher(HttpMethod.PUT, memberRoles + "/{role}");
        var revokeRole = paths.matcher(HttpMethod.DELETE, memberRoles + "/{role}");
        String teams = "/api/organizations/{organizationId}/teams";
        var createTeam = paths.matcher(HttpMethod.POST, teams);
        var changeTeam = paths.matcher(HttpMethod.PATCH, teams + "/{teamId}");
        String teamMembers = teams + "/{teamId}/members";
        var addTeamMember = paths.matcher(HttpMethod.POST, teamMembers);
        var removeTeamMember = paths.matcher(HttpMethod.DELETE, teamMembers + "/{userId}");
        String templates = "/api/organizations/{organizationId}/workflow-templates";
        String template = templates + "/{templateId}";
        var createTemplate = paths.matcher(HttpMethod.POST, templates);
        var updateTemplate = paths.matcher(HttpMethod.PATCH, template);
        var deleteTemplate = paths.matcher(HttpMethod.DELETE, template);
        String nodes = template + "/nodes";
        String node = nodes + "/{nodeId}";
        var createNode = paths.matcher(HttpMethod.POST, nodes);
        var updateNode = paths.matcher(HttpMethod.PATCH, node);
        var deleteNode = paths.matcher(HttpMethod.DELETE, node);
        String edges = template + "/edges";
        String edge = edges + "/{edgeId}";
        var createEdge = paths.matcher(HttpMethod.POST, edges);
        var replaceEdge = paths.matcher(HttpMethod.PUT, edge);
        var deleteEdge = paths.matcher(HttpMethod.DELETE, edge);
        var validateTemplate = paths.matcher(HttpMethod.POST, template + "/validate");
        String versions = template + "/versions";
        var publishTemplate = paths.matcher(HttpMethod.POST, template + "/publish");
        var createDraft = paths.matcher(HttpMethod.POST, versions + "/draft");
        String instances = "/api/organizations/{organizationId}/workflow-instances";
        String task = "/api/organizations/{organizationId}/tasks/{taskId}";
        var notificationRead = paths.matcher(HttpMethod.PUT, "/api/organizations/{organizationId}/notifications/{notificationId}/read");
        var launchInstance = paths.matcher(HttpMethod.POST, instances);
        var cancelInstance = paths.matcher(HttpMethod.POST, instances + "/{instanceId}/cancel");
        var commentTask = paths.matcher(HttpMethod.POST, task + "/comments");
        var attachTask = paths.matcher(HttpMethod.POST, task + "/attachments");
        var reassignTask = paths.matcher(HttpMethod.PUT, task + "/assignment");
        var claimTask = paths.matcher(HttpMethod.POST, task + "/claim");
        var startTask = paths.matcher(HttpMethod.POST, task + "/start");
        var completeTask = paths.matcher(HttpMethod.POST, task + "/complete");
        var approveTask = paths.matcher(HttpMethod.POST, task + "/approve");
        var rejectTask = paths.matcher(HttpMethod.POST, task + "/reject");

        http.sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .logout(AbstractHttpConfigurer::disable)
                .exceptionHandling(errors -> errors.authenticationEntryPoint(
                        new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)))
                .authorizeHttpRequests(requests -> {
                    requests.dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                            .requestMatchers(HttpMethod.GET, "/actuator/health").permitAll();
                    if (development) {
                        requests.requestMatchers(registration, login, refresh, logout).permitAll()
                                .requestMatchers(createOrganization, inviteMember, changeMembership, createTeam, changeTeam).authenticated()
                                .requestMatchers(addTeamMember, removeTeamMember).authenticated()
                                .requestMatchers(grantRole, revokeRole).authenticated()
                                .requestMatchers(createTemplate, updateTemplate, deleteTemplate).authenticated()
                                .requestMatchers(createNode, updateNode, deleteNode).authenticated()
                                .requestMatchers(createEdge, replaceEdge, deleteEdge, validateTemplate).authenticated()
                                .requestMatchers(publishTemplate, createDraft).authenticated()
                                .requestMatchers(commentTask, attachTask, reassignTask, notificationRead, launchInstance, cancelInstance, claimTask, startTask, completeTask, approveTask, rejectTask).authenticated()
                                .requestMatchers(HttpMethod.GET, "/api/organizations", "/api/organizations/{organizationId}",
                                        members, teams, teamMembers, memberRoles, templates, template, nodes, node,
                                        edges, edge, versions, versions + "/{versionId}", instances,
                                        instances + "/{instanceId}", instances + "/{instanceId}/history",
                                        instances + "/{instanceId}/definition", task, "/api/organizations/{organizationId}/tasks/my",
                                        task + "/comments", task + "/attachments", task + "/attachments/{attachmentId}",
                                        task + "/assignment-history",
                                        "/api/organizations/{organizationId}/workflow-launch-options",
                                        "/api/organizations/{organizationId}/audit", "/api/organizations/{organizationId}/analytics/overview",
                                        "/api/organizations/{organizationId}/analytics/workflows/{templateId}",
                                        "/api/organizations/{organizationId}/analytics/bottlenecks",
                                        "/api/organizations/{organizationId}/analytics/bottlenecks/{nodeId}/tasks",
                                        "/api/organizations/{organizationId}/analytics/assignees", "/api/organizations/{organizationId}/sla/tasks", "/api/organizations/{organizationId}/notifications").authenticated()
                                .requestMatchers(HttpMethod.GET, "/api/users/me").authenticated()
                                .requestMatchers(HttpMethod.GET, "/swagger-ui.html", "/swagger-ui/**",
                                        "/v3/api-docs", "/v3/api-docs/**", "/v3/api-docs.yaml").permitAll();
                    }
                    requests.anyRequest().denyAll();
                });
        if (development) {
            http.csrf(csrf -> csrf.ignoringRequestMatchers(registration, login, refresh, logout,
                            createOrganization, inviteMember, changeMembership, createTeam, changeTeam,
                            addTeamMember, removeTeamMember, grantRole, revokeRole,
                            createTemplate, updateTemplate, deleteTemplate, createNode, updateNode, deleteNode,
                            createEdge, replaceEdge, deleteEdge, validateTemplate, publishTemplate, createDraft,
                            commentTask, attachTask, reassignTask, notificationRead, launchInstance, cancelInstance, claimTask, startTask, completeTask, approveTask, rejectTask))
                    .oauth2ResourceServer(resourceServer -> resourceServer.jwt(Customizer.withDefaults()));
        }
        return http.build();
    }
}
