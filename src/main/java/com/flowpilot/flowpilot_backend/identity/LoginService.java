package com.flowpilot.flowpilot_backend.identity;

import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.util.Optional;
import java.util.UUID;

@Service
class LoginService {
    private final UserRepository users;
    private final PasswordEncoder passwordEncoder;
    private final String missingUserHash;

    LoginService(UserRepository users, PasswordEncoder passwordEncoder) {
        this.users = users;
        this.passwordEncoder = passwordEncoder;
        this.missingUserHash = passwordEncoder.encode(UUID.randomUUID().toString());
    }

    Optional<UUID> authenticate(String email, String password) {
        var user = users.findByEmailIgnoreCase(email);
        // Run a password check even when the account does not exist.
        String hash = user.map(User::getPasswordHash).orElse(missingUserHash);
        if (!passwordEncoder.matches(password, hash)) {
            return Optional.empty();
        }
        return user.filter(User::isActive).map(User::getId);
    }
}
