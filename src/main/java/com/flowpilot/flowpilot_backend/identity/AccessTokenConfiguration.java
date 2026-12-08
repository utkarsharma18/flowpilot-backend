package com.flowpilot.flowpilot_backend.identity;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Objects;

@Configuration(proxyBeanMethods = false)
@Profile("dev & !prod")
class AccessTokenConfiguration {
    static final String ISSUER = "flowpilot-dev";
    static final String AUDIENCE = "flowpilot-api";

    @Bean
    SecretKey accessTokenSigningKey(@Value("${FLOWPILOT_JWT_SECRET:}") String encodedKey) {
        byte[] key;
        try {
            key = Base64.getDecoder().decode(encodedKey);
        } catch (IllegalArgumentException exception) {
            throw new IllegalStateException("FLOWPILOT_JWT_SECRET must be Base64-encoded.");
        }
        if (key.length < 32) {
            throw new IllegalStateException("FLOWPILOT_JWT_SECRET must encode at least 32 random bytes.");
        }
        return new SecretKeySpec(key, "HmacSHA256");
    }

    @Bean
    JwtEncoder accessTokenEncoder(SecretKey accessTokenSigningKey) {
        return NimbusJwtEncoder.withSecretKey(accessTokenSigningKey).algorithm(MacAlgorithm.HS256).build();
    }

    @Bean
    JwtDecoder accessTokenDecoder(SecretKey accessTokenSigningKey) {
        var decoder = NimbusJwtDecoder.withSecretKey(accessTokenSigningKey).macAlgorithm(MacAlgorithm.HS256).build();
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                new JwtTimestampValidator(Duration.ZERO),
                new JwtIssuerValidator(ISSUER),
                new JwtClaimValidator<Instant>("exp", Objects::nonNull),
                new JwtClaimValidator<List<String>>("aud", audiences -> audiences != null && audiences.contains(AUDIENCE))));
        return decoder;
    }
}
