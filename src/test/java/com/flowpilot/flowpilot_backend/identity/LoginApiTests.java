package com.flowpilot.flowpilot_backend.identity;

import com.flowpilot.flowpilot_backend.DevApiTestSupport;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwtValidationException;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
@EnabledIfSystemProperty(named = "flowpilot.integration-tests", matches = "true")
@Transactional
class LoginApiTests extends DevApiTestSupport {
    private static final String TEST_PASSWORD = "example password for tests";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private JwtDecoder jwtDecoder;

    @Autowired
    private JwtEncoder jwtEncoder;

    @Autowired
    private AccessTokenService accessTokens;

    @Autowired
    private AuthRateLimiter rateLimiter;

    @Test
    void loginThrottleReturnsRetryAfterWithoutChangingOtherClients() throws Exception {
        String address = "192.0.2.10";
        for (int request = 0; request < 60; request++) {
            rateLimiter.check(AuthRateLimiter.Action.LOGIN, address);
        }
        String credentials = "{\"email\":\"missing@example.test\",\"password\":\"example password\"}";
        mvc.perform(post("/api/auth/login").with(request -> {
                    request.setRemoteAddr(address);
                    return request;
                }).contentType(MediaType.APPLICATION_JSON).content(credentials))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists(HttpHeaders.RETRY_AFTER))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"));
        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON).content(credentials))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void registeredUserCanLogInReadTheirProfileRefreshAndLogOut() throws Exception {
        String email = "journey-" + UUID.randomUUID() + "@example.test";
        var registration = mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"%s","fullName":"Journey Tester","password":"%s"}
                                """.formatted(email, TEST_PASSWORD)))
                .andExpect(status().isCreated()).andReturn().getResponse();
        String accountId = JsonPath.read(registration.getContentAsString(), "$.id");

        String refreshToken = loginRefreshToken(email);
        var refresh = mvc.perform(post("/api/auth/refresh").contentType(MediaType.APPLICATION_JSON)
                        .content(refreshBody(refreshToken)))
                .andExpect(status().isOk()).andReturn().getResponse();
        String accessToken = JsonPath.read(refresh.getContentAsString(), "$.accessToken");
        String replacement = JsonPath.read(refresh.getContentAsString(), "$.refreshToken");

        mvc.perform(get("/api/users/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(accountId))
                .andExpect(jsonPath("$.email").value(email));
        mvc.perform(post("/api/auth/logout").contentType(MediaType.APPLICATION_JSON)
                        .content(refreshBody(replacement)))
                .andExpect(status().isNoContent());
        mvc.perform(post("/api/auth/refresh").contentType(MediaType.APPLICATION_JSON)
                        .content(refreshBody(replacement)))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void returnsAVerifiableAccessTokenWithoutGrantingOrganizationAccess() throws Exception {
        String email = insertAccount("ACTIVE");

        var response = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(body(email.toLowerCase(Locale.ROOT), TEST_PASSWORD)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.expiresIn").value(900))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(header().doesNotExist("Set-Cookie"))
                .andReturn().getResponse();

        String token = JsonPath.read(response.getContentAsString(), "$.accessToken");
        var jwt = jwtDecoder.decode(token);
        UUID userId = jdbc.queryForObject("SELECT id FROM users WHERE email = ?", UUID.class, email);
        assertThat(jwt.getSubject()).isEqualTo(userId.toString());
        assertThat(jwt.getAudience()).containsExactly(AccessTokenConfiguration.AUDIENCE);
        assertThat(Duration.between(jwt.getIssuedAt(), jwt.getExpiresAt())).isEqualTo(Duration.ofMinutes(15));
        assertThat(jwt.getClaims()).doesNotContainKeys("email", "password", "passwordHash");

        mvc.perform(get("/api/users/me"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/users/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(jsonPath("$.id").value(userId.toString()))
                .andExpect(jsonPath("$.email").value(email))
                .andExpect(jsonPath("$.fullName").value("Demo User"))
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.timezone").value("UTC"))
                .andExpect(jsonPath("$.passwordHash").doesNotHaveJsonPath());

        String organizationPath = "/api/organizations/" + UUID.randomUUID();
        mvc.perform(get(organizationPath).header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isNotFound());
        int signatureStart = token.lastIndexOf('.') + 1;
        String changedToken = token.substring(0, signatureStart)
                + (token.charAt(signatureStart) == 'A' ? 'B' : 'A') + token.substring(signatureStart + 1);
        mvc.perform(get(organizationPath).header(HttpHeaders.AUTHORIZATION, "Bearer " + changedToken))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void returnsTheSameErrorForFailedCredentialChecks() throws Exception {
        assertRejected(insertAccount("ACTIVE"), "wrong password");
        assertRejected(insertAccount("SUSPENDED"), TEST_PASSWORD);
        assertRejected(UUID.randomUUID() + "@example.test", TEST_PASSWORD);
    }

    @Test
    void deniesProfileAccessForASuspendedAccountEvenWithAValidToken() throws Exception {
        String email = insertAccount("SUSPENDED");
        UUID id = jdbc.queryForObject("SELECT id FROM users WHERE email = ?", UUID.class, email);

        mvc.perform(get("/api/users/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + accessTokens.issue(id)))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void rotatesARefreshTokenOnceAndKeepsTheOriginalExpiration() throws Exception {
        String email = insertAccount("ACTIVE");
        var login = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(body(email, TEST_PASSWORD)))
                .andExpect(status().isOk())
                .andReturn().getResponse();
        String original = JsonPath.read(login.getContentAsString(), "$.refreshToken");
        UUID userId = jdbc.queryForObject("SELECT id FROM users WHERE email = ?", UUID.class, email);
        String hash = jdbc.queryForObject("SELECT token_hash FROM refresh_sessions WHERE user_id = ?", String.class, userId);
        assertThat(hash).matches("[0-9a-f]{64}").isNotEqualTo(original);

        var rotated = mvc.perform(post("/api/auth/refresh").contentType(MediaType.APPLICATION_JSON)
                        .content(refreshBody(original)))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andReturn().getResponse();
        String replacement = JsonPath.read(rotated.getContentAsString(), "$.refreshToken");
        String accessToken = JsonPath.read(rotated.getContentAsString(), "$.accessToken");
        assertThat(replacement).isNotEqualTo(original);
        assertThat(jwtDecoder.decode(accessToken).getSubject()).isEqualTo(userId.toString());
        assertThat(jdbc.queryForObject("SELECT count(DISTINCT expires_at) FROM refresh_sessions WHERE user_id = ?",
                Long.class, userId)).isEqualTo(1L);

        mvc.perform(post("/api/auth/refresh").contentType(MediaType.APPLICATION_JSON)
                        .content(refreshBody(original)))
                .andExpect(status().isUnauthorized());
        jdbc.update("UPDATE refresh_sessions SET expires_at = CURRENT_TIMESTAMP WHERE user_id = ?", userId);
        mvc.perform(post("/api/auth/refresh").contentType(MediaType.APPLICATION_JSON)
                        .content(refreshBody(replacement)))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void logoutRevokesTheRotatedSessionAndLeavesOtherSessionsAvailable() throws Exception {
        String email = insertAccount("ACTIVE");
        String original = loginRefreshToken(email);
        String otherSession = loginRefreshToken(email);
        var rotation = mvc.perform(post("/api/auth/refresh").contentType(MediaType.APPLICATION_JSON)
                        .content(refreshBody(original)))
                .andExpect(status().isOk()).andReturn().getResponse();
        String replacement = JsonPath.read(rotation.getContentAsString(), "$.refreshToken");

        for (String token : List.of(original, original, "A".repeat(43))) {
            mvc.perform(post("/api/auth/logout").contentType(MediaType.APPLICATION_JSON)
                            .content(refreshBody(token)))
                    .andExpect(status().isNoContent());
        }
        mvc.perform(post("/api/auth/refresh").contentType(MediaType.APPLICATION_JSON)
                        .content(refreshBody(replacement)))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/auth/refresh").contentType(MediaType.APPLICATION_JSON)
                        .content(refreshBody(otherSession)))
                .andExpect(status().isOk());
    }

    private String loginRefreshToken(String email) throws Exception {
        var response = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(body(email, TEST_PASSWORD)))
                .andExpect(status().isOk()).andReturn().getResponse();
        return JsonPath.read(response.getContentAsString(), "$.refreshToken");
    }

    private String refreshBody(String token) {
        return "{\"refreshToken\":\"" + token + "\"}";
    }

    @Test
    void rejectsSignedTokensThatAreExpiredOrForAnotherAudience() {
        Instant now = Instant.now();
        var claims = JwtClaimsSet.builder()
                .issuer(AccessTokenConfiguration.ISSUER)
                .subject(UUID.randomUUID().toString())
                .issuedAt(now.minusSeconds(60))
                .audience(List.of(AccessTokenConfiguration.AUDIENCE))
                .expiresAt(now.minusSeconds(1));
        assertRejectedToken(claims.build());
        assertRejectedToken(claims.audience(List.of("another-api")).expiresAt(now.plusSeconds(60)).build());
    }

    private void assertRejectedToken(JwtClaimsSet claims) {
        var header = JwsHeader.with(MacAlgorithm.HS256).build();
        String token = jwtEncoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
        assertThatThrownBy(() -> jwtDecoder.decode(token)).isInstanceOf(JwtValidationException.class);
    }

    private void assertRejected(String email, String password) throws Exception {
        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(body(email, password)))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.detail").value("Invalid email or password."));
    }

    private String insertAccount(String status) {
        UUID id = UUID.randomUUID();
        String email = "Demo-" + id + "@example.test";
        jdbc.update("INSERT INTO users (id, email, password_hash, full_name, status) VALUES (?, ?, ?, ?, ?)",
                id, email, passwordEncoder.encode(TEST_PASSWORD), "Demo User", status);
        return email;
    }

    private String body(String email, String password) {
        return """
                {"email":"%s","password":"%s"}
                """.formatted(email, password);
    }
}
