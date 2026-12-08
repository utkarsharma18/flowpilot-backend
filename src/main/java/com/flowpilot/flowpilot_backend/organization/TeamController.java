package com.flowpilot.flowpilot_backend.organization;

import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.UUID;

@RestController
@Profile("dev & !prod")
@RequestMapping("/api/organizations/{organizationId}/teams")
@SecurityRequirement(name = "bearerAuth")
class TeamController {
    private final TeamService teams;

    TeamController(TeamService teams) {
        this.teams = teams;
    }

    @GetMapping
    public TeamService.TeamPage list(@PathVariable("organizationId") UUID organizationId,
            @Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt,
            @RequestParam(name = "page", defaultValue = "0") @Min(0) int page,
            @RequestParam(name = "size", defaultValue = "20") @Min(1) @Max(100) int size) {
        return teams.list(organizationId, accountId(jwt), page, size);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public TeamService.Team create(@PathVariable("organizationId") UUID organizationId,
            @Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt, @Valid @RequestBody CreateTeam request) {
        return teams.create(organizationId, accountId(jwt), request.name(), request.description());
    }

    @PatchMapping("/{teamId}")
    public TeamService.Team update(@PathVariable("organizationId") UUID organizationId,
            @PathVariable("teamId") UUID teamId, @Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody UpdateTeam request) {
        return teams.update(organizationId, accountId(jwt), teamId, request.name(), request.description());
    }

    @GetMapping("/{teamId}/members")
    public TeamService.TeamMemberPage listMembers(@PathVariable("organizationId") UUID organizationId,
            @PathVariable("teamId") UUID teamId, @Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt,
            @RequestParam(name = "page", defaultValue = "0") @Min(0) int page,
            @RequestParam(name = "size", defaultValue = "20") @Min(1) @Max(100) int size) {
        return teams.listMembers(organizationId, accountId(jwt), teamId, page, size);
    }

    @PostMapping("/{teamId}/members")
    @ResponseStatus(HttpStatus.CREATED)
    public TeamService.TeamMember addMember(@PathVariable("organizationId") UUID organizationId,
            @PathVariable("teamId") UUID teamId, @Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody AddTeamMember request) {
        return teams.addMember(organizationId, accountId(jwt), teamId, request.userId());
    }

    @DeleteMapping("/{teamId}/members/{userId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void removeMember(@PathVariable("organizationId") UUID organizationId, @PathVariable("teamId") UUID teamId,
            @PathVariable("userId") UUID userId, @Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt) {
        teams.removeMember(organizationId, accountId(jwt), teamId, userId);
    }

    @ExceptionHandler(TeamService.TeamNotFoundException.class)
    ProblemDetail handleNotFound(TeamService.TeamNotFoundException exception) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, exception.getMessage());
    }

    @ExceptionHandler(TeamService.DuplicateTeamNameException.class)
    ProblemDetail handleDuplicateName() {
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, "The team name is already in use in this organization.");
    }

    @ExceptionHandler(TeamService.DuplicateTeamMemberException.class)
    ProblemDetail handleDuplicateMember() {
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, "The user already belongs to this team.");
    }

    private UUID accountId(Jwt jwt) {
        try {
            return UUID.fromString(jwt.getSubject());
        } catch (IllegalArgumentException | NullPointerException exception) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid account identity.");
        }
    }

    record CreateTeam(@NotBlank @Size(max = 120) String name, @Size(max = 2000) String description) {
        CreateTeam {
            name = name == null ? null : name.strip();
        }
    }

    record UpdateTeam(@Size(min = 1, max = 120) String name, @Size(max = 2000) String description) {
        UpdateTeam {
            name = name == null ? null : name.strip();
        }
    }

    record AddTeamMember(@NotNull UUID userId) {
    }
}
