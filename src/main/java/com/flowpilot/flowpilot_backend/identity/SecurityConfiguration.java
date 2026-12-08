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
                                .requestMatchers(HttpMethod.GET, "/api/organizations/{organizationId}",
                                        members, teams, teamMembers, memberRoles).authenticated()
                                .requestMatchers(HttpMethod.GET, "/api/users/me").authenticated()
                                .requestMatchers(HttpMethod.GET, "/swagger-ui.html", "/swagger-ui/**",
                                        "/v3/api-docs", "/v3/api-docs/**", "/v3/api-docs.yaml").permitAll();
                    }
                    requests.anyRequest().denyAll();
                });
        if (development) {
            http.csrf(csrf -> csrf.ignoringRequestMatchers(registration, login, refresh, logout,
                            createOrganization, inviteMember, changeMembership, createTeam, changeTeam,
                            addTeamMember, removeTeamMember, grantRole, revokeRole))
                    .oauth2ResourceServer(resourceServer -> resourceServer.jwt(Customizer.withDefaults()));
        }
        return http.build();
    }
}
