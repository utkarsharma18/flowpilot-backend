package com.flowpilot.flowpilot_backend.identity;

import org.springframework.context.annotation.Profile;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Service
@Profile("dev & !prod")
class AccessTokenService {
    static final Duration LIFETIME = Duration.ofMinutes(15);
    private final JwtEncoder encoder;

    AccessTokenService(JwtEncoder encoder) {
        this.encoder = encoder;
    }

    String issue(UUID userId) {
        Instant now = Instant.now();
        var claims = JwtClaimsSet.builder()
                .issuer(AccessTokenConfiguration.ISSUER)
                .audience(List.of(AccessTokenConfiguration.AUDIENCE))
                .subject(userId.toString())
                .issuedAt(now)
                .expiresAt(now.plus(LIFETIME))
                .build();
        var header = JwsHeader.with(MacAlgorithm.HS256).build();
        return encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
    }
}
