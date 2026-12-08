package com.flowpilot.flowpilot_backend.identity;

import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.SecuritySchemeType;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.security.SecurityScheme;
import org.springframework.context.annotation.Profile;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.UUID;

@RestController
@Profile("dev & !prod")
@SecurityScheme(name = "bearerAuth", type = SecuritySchemeType.HTTP, scheme = "bearer", bearerFormat = "JWT")
class UserProfileController {
    private final UserProfileService profiles;

    UserProfileController(UserProfileService profiles) {
        this.profiles = profiles;
    }

    @GetMapping("/api/users/me")
    @SecurityRequirement(name = "bearerAuth")
    public ResponseEntity<UserProfileService.ProfileResponse> getProfile(
            @Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt) {
        UUID userId;
        try {
            userId = UUID.fromString(jwt.getSubject());
        } catch (IllegalArgumentException | NullPointerException exception) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid account identity.");
        }
        var profile = profiles.findActiveProfile(userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Account is unavailable."));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(profile);
    }
}
