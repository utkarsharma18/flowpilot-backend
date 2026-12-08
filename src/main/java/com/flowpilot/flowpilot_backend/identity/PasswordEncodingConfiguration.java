package com.flowpilot.flowpilot_backend.identity;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.crypto.password.DelegatingPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.crypto.password.Pbkdf2PasswordEncoder;

import java.util.Map;

@Configuration(proxyBeanMethods = false)
class PasswordEncodingConfiguration {
    @Bean
    PasswordEncoder passwordEncoder() {
        String currentId = "pbkdf2-sha256-600000";
        var current = new Pbkdf2PasswordEncoder("", 16, 600_000,
                Pbkdf2PasswordEncoder.SecretKeyFactoryAlgorithm.PBKDF2WithHmacSHA256);
        var encoder = new DelegatingPasswordEncoder(currentId, Map.of(currentId, current));
        // Registration originally stored PBKDF2 hashes without an algorithm prefix.
        encoder.setDefaultPasswordEncoderForMatches(Pbkdf2PasswordEncoder.defaultsForSpringSecurity_v5_8());
        return encoder;
    }
}
