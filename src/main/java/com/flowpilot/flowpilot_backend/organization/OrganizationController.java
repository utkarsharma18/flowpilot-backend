package com.flowpilot.flowpilot_backend.organization;

import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.net.URI;
import java.util.List;
import java.util.UUID;

@RestController
@Profile("dev & !prod")
@SecurityRequirement(name = "bearerAuth")
class OrganizationController {
    private final OrganizationService organizations;

    OrganizationController(OrganizationService organizations) {
        this.organizations = organizations;
    }

    @PostMapping("/api/organizations")
    public ResponseEntity<OrganizationResponse> createOrganization(
            @Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody CreateOrganizationRequest request) {
        try {
            var created = organizations.create(accountId(jwt), request.name(), request.slug())
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT,
                            "The organization slug is already in use."));
            return ResponseEntity.created(URI.create("/api/organizations/" + created.id())).body(created);
        } catch (OrganizationService.InactiveCreatorException exception) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Account is unavailable.");
        }
    }

    private UUID accountId(Jwt jwt) {
        try {
            return UUID.fromString(jwt.getSubject());
        } catch (IllegalArgumentException | NullPointerException exception) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid account identity.");
        }
    }

    record CreateOrganizationRequest(@NotBlank @Size(max = 160) String name,
                                     @NotBlank @Size(max = 100)
                                     @Pattern(regexp = "[a-z0-9]+(?:-[a-z0-9]+)*") String slug) {
        CreateOrganizationRequest {
            name = name == null ? null : name.strip();
        }
    }

    @GetMapping("/api/organizations")
    public List<OrganizationService.OrganizationMembership> listOrganizations(
            @Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt) {
        return organizations.listForAccount(accountId(jwt));
    }

    @GetMapping("/api/organizations/{id}")
    public OrganizationResponse getOrganization(@PathVariable("id") UUID id,
            @Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt) {
        return organizations.findForMember(id, accountId(jwt))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                        "The requested organization could not be found."));
    }
}
