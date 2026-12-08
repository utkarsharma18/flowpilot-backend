package com.flowpilot.flowpilot_backend.identity;

import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.crypto.password.Pbkdf2PasswordEncoder;

import static org.assertj.core.api.Assertions.assertThat;

class PasswordEncodingConfigurationTests {
    private static final String TEST_PASSWORD = "example password for tests";
    private final PasswordEncoder encoder = new PasswordEncodingConfiguration().passwordEncoder();

    @Test
    void encodesWithDistinctSaltsAndRejectsTheWrongPassword() {
        String first = encoder.encode(TEST_PASSWORD);
        String second = encoder.encode(TEST_PASSWORD);

        assertThat(first).startsWith("{pbkdf2-sha256-600000}").isNotEqualTo(second);
        assertThat(encoder.matches(TEST_PASSWORD, first)).isTrue();
        assertThat(encoder.matches(TEST_PASSWORD, second)).isTrue();
        assertThat(encoder.matches("wrong password", first)).isFalse();
    }

    @Test
    void verifiesHashesFromEarlierRegistrations() {
        String earlierHash = Pbkdf2PasswordEncoder.defaultsForSpringSecurity_v5_8().encode(TEST_PASSWORD);

        assertThat(encoder.matches(TEST_PASSWORD, earlierHash)).isTrue();
        assertThat(encoder.upgradeEncoding(earlierHash)).isTrue();
    }
}
