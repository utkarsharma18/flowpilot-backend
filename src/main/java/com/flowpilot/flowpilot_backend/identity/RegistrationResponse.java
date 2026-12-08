package com.flowpilot.flowpilot_backend.identity;

import java.util.UUID;

record RegistrationResponse(UUID id, String email, String fullName) {
}
