package com.flowpilot.flowpilot_backend.organization;

import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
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
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.UUID;

@RestController
@Profile("dev & !prod")
@RequestMapping("/api/organizations/{organizationId}/members")
@SecurityRequirement(name = "bearerAuth")
class MembershipController {
    private final MembershipService memberships;

    MembershipController(MembershipService memberships) {
        this.memberships = memberships;
    }

    @GetMapping
    public MembershipService.MembershipPage list(@PathVariable("organizationId") UUID organizationId,
            @Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt,
            @RequestParam(name = "page", defaultValue = "0") @Min(0) int page,
            @RequestParam(name = "size", defaultValue = "20") @Min(1) @Max(100) int size) {
        return memberships.list(organizationId, accountId(jwt), page, size);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public MembershipService.Membership invite(@PathVariable("organizationId") UUID organizationId,
            @Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt, @Valid @RequestBody Invitation request) {
        return memberships.invite(organizationId, accountId(jwt), request.email());
    }

    @PatchMapping("/{membershipId}")
    public MembershipService.Membership changeStatus(@PathVariable("organizationId") UUID organizationId,
            @PathVariable("membershipId") UUID membershipId, @Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody StatusChange request) {
        return memberships.changeStatus(organizationId, accountId(jwt), membershipId, request.status());
    }

    @GetMapping("/{membershipId}/roles")
    public List<String> listRoles(@PathVariable("organizationId") UUID organizationId,
            @PathVariable("membershipId") UUID membershipId, @Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt) {
        return memberships.listRoles(organizationId, accountId(jwt), membershipId);
    }

    @PutMapping("/{membershipId}/roles/{role}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void grantRole(@PathVariable("organizationId") UUID organizationId,
            @PathVariable("membershipId") UUID membershipId, @PathVariable("role") MembershipService.AssignableRole role,
            @Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt) {
        memberships.grantRole(organizationId, accountId(jwt), membershipId, role);
    }

    @DeleteMapping("/{membershipId}/roles/{role}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void revokeRole(@PathVariable("organizationId") UUID organizationId,
            @PathVariable("membershipId") UUID membershipId, @PathVariable("role") MembershipService.AssignableRole role,
            @Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt) {
        memberships.revokeRole(organizationId, accountId(jwt), membershipId, role);
    }

    @ExceptionHandler(MembershipService.MembershipException.class)
    ProblemDetail handleMembershipError(MembershipService.MembershipException exception) {
        HttpStatus status = exception.failure() == MembershipService.Failure.NOT_FOUND
                ? HttpStatus.NOT_FOUND : HttpStatus.CONFLICT;
        return ProblemDetail.forStatusAndDetail(status, exception.getMessage());
    }

    private UUID accountId(Jwt jwt) {
        try {
            return UUID.fromString(jwt.getSubject());
        } catch (IllegalArgumentException | NullPointerException exception) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid account identity.");
        }
    }

    record Invitation(@NotBlank @Email @Size(max = 320) String email) {
        Invitation {
            email = email == null ? null : email.strip();
        }
    }

    record StatusChange(@NotNull MembershipService.Status status) {
    }
}
