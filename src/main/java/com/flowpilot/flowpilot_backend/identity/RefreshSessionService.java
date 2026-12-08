package com.flowpilot.flowpilot_backend.identity;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;

@Service
@Profile("dev & !prod")
class RefreshSessionService {
    private final JdbcClient jdbc;
    private final AccessTokenService accessTokens;
    private final SecureRandom random = new SecureRandom();

    RefreshSessionService(JdbcClient jdbc, AccessTokenService accessTokens) {
        this.jdbc = jdbc;
        this.accessTokens = accessTokens;
    }

    @Transactional
    public TokenResponse start(UUID userId) {
        return issue(userId, UUID.randomUUID(), OffsetDateTime.now(ZoneOffset.UTC).plusDays(7));
    }

    @Transactional
    public Optional<TokenResponse> rotate(String refreshToken) {
        String tokenHash = hash(refreshToken);
        var sessionId = lockSession(tokenHash);
        if (sessionId.isEmpty()) {
            return Optional.empty();
        }
        return jdbc.sql("""
                UPDATE refresh_sessions AS rs
                SET revoked_at = CURRENT_TIMESTAMP
                FROM users AS account
                WHERE rs.token_hash = :hash AND rs.revoked_at IS NULL
                  AND rs.expires_at > CURRENT_TIMESTAMP
                  AND account.id = rs.user_id AND account.status = 'ACTIVE'
                RETURNING rs.user_id, rs.expires_at
                """)
                .param("hash", tokenHash)
                .query((row, index) -> new Session(
                        row.getObject("user_id", UUID.class), row.getObject("expires_at", OffsetDateTime.class)))
                .optional()
                .map(session -> issue(session.userId(), sessionId.orElseThrow(), session.expiresAt()));
    }

    @Transactional
    public void revoke(String refreshToken) {
        lockSession(hash(refreshToken)).ifPresent(sessionId -> jdbc.sql("""
                UPDATE refresh_sessions SET revoked_at = CURRENT_TIMESTAMP
                WHERE session_id = :sessionId AND revoked_at IS NULL
                """).param("sessionId", sessionId).update());
    }

    private Optional<UUID> lockSession(String tokenHash) {
        // Serialize refresh and logout for the account before inspecting or changing its session tokens.
        return jdbc.sql("""
                SELECT rs.session_id FROM refresh_sessions AS rs
                JOIN users AS account ON account.id = rs.user_id
                WHERE rs.token_hash = :hash
                FOR UPDATE OF account
                """).param("hash", tokenHash).query(UUID.class).optional();
    }

    private TokenResponse issue(UUID userId, UUID sessionId, OffsetDateTime expiresAt) {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String refreshToken = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        jdbc.sql("""
                INSERT INTO refresh_sessions (token_hash, user_id, session_id, expires_at)
                VALUES (:hash, :userId, :sessionId, :expiresAt)
                """)
                .param("hash", hash(refreshToken))
                .param("userId", userId)
                .param("sessionId", sessionId)
                .param("expiresAt", expiresAt)
                .update();
        return new TokenResponse(accessTokens.issue(userId), "Bearer", AccessTokenService.LIFETIME.toSeconds(), refreshToken);
    }

    private static String hash(String refreshToken) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(refreshToken.getBytes(StandardCharsets.US_ASCII));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable.", exception);
        }
    }

    private record Session(UUID userId, OffsetDateTime expiresAt) {
    }

    record TokenResponse(String accessToken, String tokenType, long expiresIn, String refreshToken) {
        @Override
        public String toString() {
            return "TokenResponse[credentials=redacted]";
        }
    }
}
