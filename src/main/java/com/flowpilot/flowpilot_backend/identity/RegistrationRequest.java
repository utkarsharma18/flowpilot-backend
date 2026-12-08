package com.flowpilot.flowpilot_backend.identity;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

record RegistrationRequest(
        @NotBlank @Email @Size(max = 320) String email,
        @NotBlank @Size(max = 160) String fullName,
        @NotBlank @Size(min = 15, max = 128) String password) {

    RegistrationRequest {
        email = email == null ? null : email.strip();
        fullName = fullName == null ? null : fullName.strip();
    }

    @Override
    public String toString() {
        return "RegistrationRequest[redacted]";
    }
}
