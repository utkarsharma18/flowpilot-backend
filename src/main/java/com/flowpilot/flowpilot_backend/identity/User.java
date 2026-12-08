package com.flowpilot.flowpilot_backend.identity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "users")
class User {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(nullable = false, length = 320)
    private String email;

    @Column(name = "password_hash", nullable = false, columnDefinition = "text")
    private String passwordHash;

    @Column(name = "full_name", nullable = false, length = 160)
    private String fullName;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Status status;

    @Column(nullable = false, length = 80)
    private String timezone;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected User() {
    }

    User(String email, String passwordHash, String fullName) {
        this.email = email;
        this.passwordHash = passwordHash;
        this.fullName = fullName;
        this.status = Status.ACTIVE;
        this.timezone = "UTC";
        this.createdAt = Instant.now();
        this.updatedAt = createdAt;
    }

    UUID getId() {
        return id;
    }

    String getPasswordHash() {
        return passwordHash;
    }

    String getEmail() {
        return email;
    }

    String getFullName() {
        return fullName;
    }

    Status getStatus() {
        return status;
    }

    String getTimezone() {
        return timezone;
    }

    boolean isActive() {
        return status == Status.ACTIVE;
    }

    enum Status {
        ACTIVE,
        SUSPENDED
    }
}
