package com.flowpilot.flowpilot_backend.organization;

import org.springframework.data.repository.Repository;

import java.util.Optional;
import java.util.UUID;

interface OrganizationRepository extends Repository<Organization, UUID> {
    Optional<Organization> findById(UUID id);
}
