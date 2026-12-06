package com.flowpilot.flowpilot_backend.organization;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;
import java.util.UUID;

@Service
class OrganizationService {
    private final OrganizationRepository organizations;

    OrganizationService(OrganizationRepository organizations) {
        this.organizations = organizations;
    }

    @Transactional(readOnly = true)
    public Optional<OrganizationResponse> findById(UUID id) {
        return organizations.findById(id)
                .map(organization -> new OrganizationResponse(organization.getId(),
                        organization.getName(), organization.getSlug(), organization.getStatus()));
    }
}
