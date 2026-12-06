package com.flowpilot.flowpilot_backend.organization;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.util.UUID;

@Entity
@Table(name = "organizations")
class Organization {
    @Id
    private UUID id;
    private String name;
    private String slug;
    private String status;

    protected Organization() {
    }

    UUID getId() {
        return id;
    }

    String getName() {
        return name;
    }

    String getSlug() {
        return slug;
    }

    String getStatus() {
        return status;
    }
}
