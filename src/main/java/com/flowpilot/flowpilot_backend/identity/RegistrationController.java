package com.flowpilot.flowpilot_backend.identity;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@Profile("dev & !prod")
class RegistrationController {
    private final RegistrationService registration;
    private final AuthRateLimiter rateLimiter;

    RegistrationController(RegistrationService registration, AuthRateLimiter rateLimiter) {
        this.registration = registration;
        this.rateLimiter = rateLimiter;
    }

    @PostMapping("/api/auth/register")
    @ResponseStatus(HttpStatus.CREATED)
    public RegistrationResponse register(@Valid @RequestBody RegistrationRequest request, HttpServletRequest http) {
        rateLimiter.check(AuthRateLimiter.Action.REGISTER, http.getRemoteAddr());
        try {
            return registration.register(request);
        } catch (RegistrationService.EmailAlreadyRegisteredException exception) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "The email is already registered.");
        }
    }
}
