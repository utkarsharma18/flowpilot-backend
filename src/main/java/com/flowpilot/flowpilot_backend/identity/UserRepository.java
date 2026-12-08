package com.flowpilot.flowpilot_backend.identity;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

interface UserRepository extends JpaRepository<User, UUID> {
    @Query("select account from User account where lower(account.email) = lower(:email)")
    Optional<User> findByEmailIgnoreCase(@Param("email") String email);
}
