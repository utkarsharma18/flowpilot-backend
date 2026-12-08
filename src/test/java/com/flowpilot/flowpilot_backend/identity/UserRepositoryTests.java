package com.flowpilot.flowpilot_backend.identity;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.util.Locale;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@EnabledIfSystemProperty(named = "flowpilot.integration-tests", matches = "true")
@Transactional
class UserRepositoryTests {
    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private UserRepository users;

    @Test
    void findsAnAccountRegardlessOfEmailCase() {
        String email = "Demo-" + UUID.randomUUID() + "@example.test";
        insertUser(email);

        assertThat(users.findByEmailIgnoreCase(email.toLowerCase(Locale.ROOT))).isPresent();
    }

    @Test
    void rejectsAnEmailThatDiffersOnlyInCase() {
        String email = "Demo-" + UUID.randomUUID() + "@example.test";
        insertUser(email);

        assertThatThrownBy(() -> insertUser(email.toLowerCase(Locale.ROOT)))
                .isInstanceOf(DuplicateKeyException.class);
    }

    private void insertUser(String email) {
        jdbc.update("INSERT INTO users (id, email, password_hash, full_name) VALUES (?, ?, ?, ?)",
                UUID.randomUUID(), email, "test-placeholder", "Demo User");
    }
}
