package com.flowpilot.flowpilot_backend.organization;

import java.util.UUID;

public record OrganizationResponse(UUID id, String name, String slug, String status) {
}
