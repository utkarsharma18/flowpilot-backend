package com.flowpilot.flowpilot_backend.identity;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AuthRateLimiterTests {
    @Test
    void limitsEachAddressAndActionAndAllowsRequestsAfterTheWindow() {
        var time = new AtomicLong();
        var limiter = new AuthRateLimiter(time::get);
        for (int request = 0; request < 60; request++) {
            limiter.check(AuthRateLimiter.Action.LOGIN, "192.0.2.1");
        }
        time.set(Duration.ofSeconds(10).toNanos());
        assertThatThrownBy(() -> limiter.check(AuthRateLimiter.Action.LOGIN, "192.0.2.1"))
                .isInstanceOfSatisfying(ResponseStatusException.class, error -> {
                    assertThat(error.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
                    assertThat(error.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("50");
                });
        limiter.check(AuthRateLimiter.Action.REFRESH, "192.0.2.1");
        limiter.check(AuthRateLimiter.Action.LOGIN, "192.0.2.2");
        time.set(Duration.ofMinutes(1).toNanos());
        limiter.check(AuthRateLimiter.Action.LOGIN, "192.0.2.1");
    }
}
