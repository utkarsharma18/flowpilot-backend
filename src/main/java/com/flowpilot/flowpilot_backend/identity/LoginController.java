package com.flowpilot.flowpilot_backend.identity;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.context.annotation.Profile;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@Profile("dev & !prod")
class LoginController {
    private final LoginService login;
    private final RefreshSessionService sessions;
    private final AuthRateLimiter rateLimiter;

    LoginController(LoginService login, RefreshSessionService sessions, AuthRateLimiter rateLimiter) {
        this.login = login;
        this.sessions = sessions;
        this.rateLimiter = rateLimiter;
    }

    @PostMapping("/api/auth/login")
    public ResponseEntity<RefreshSessionService.TokenResponse> login(@Valid @RequestBody LoginRequest request,
                                                                    HttpServletRequest http) {
        rateLimiter.check(AuthRateLimiter.Action.LOGIN, http.getRemoteAddr());
        var userId = login.authenticate(request.email(), request.password())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid email or password."));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(sessions.start(userId));
    }

    @PostMapping("/api/auth/refresh")
    public ResponseEntity<RefreshSessionService.TokenResponse> refresh(@Valid @RequestBody RefreshRequest request,
                                                                      HttpServletRequest http) {
        rateLimiter.check(AuthRateLimiter.Action.REFRESH, http.getRemoteAddr());
        var response = sessions.rotate(request.refreshToken())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid refresh token."));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(response);
    }

    @PostMapping("/api/auth/logout")
    public ResponseEntity<Void> logout(@Valid @RequestBody RefreshRequest request) {
        sessions.revoke(request.refreshToken());
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    record RefreshRequest(@NotBlank @Pattern(regexp = "[A-Za-z0-9_-]{43}") String refreshToken) {
        @Override
        public String toString() {
            return "RefreshRequest[redacted]";
        }
    }

    record LoginRequest(@NotBlank @Email @Size(max = 320) String email,
                        @NotBlank @Size(max = 128) String password) {
        LoginRequest {
            email = email == null ? null : email.strip();
        }

        @Override
        public String toString() {
            return "LoginRequest[redacted]";
        }
    }
}
