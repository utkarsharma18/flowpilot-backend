package com.flowpilot.flowpilot_backend.identity;

import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;
import java.util.function.LongSupplier;

@Component
@Profile("dev & !prod")
class AuthRateLimiter {
    private static final long WINDOW_NANOS = Duration.ofMinutes(1).toNanos();
    private static final int MAX_ADDRESSES_PER_ACTION = 4096;

    enum Action {
        LOGIN(60), REGISTER(30), REFRESH(120);

        private final int limit;

        Action(int limit) {
            this.limit = limit;
        }
    }

    private final LongSupplier nanoTime;
    private final Map<Action, Map<String, Integer>> attempts = new EnumMap<>(Action.class);
    private long windowStart;

    AuthRateLimiter() {
        this(System::nanoTime);
    }

    AuthRateLimiter(LongSupplier nanoTime) {
        this.nanoTime = nanoTime;
        this.windowStart = nanoTime.getAsLong();
    }

    synchronized void check(Action action, String address) {
        long now = nanoTime.getAsLong();
        long elapsed = now - windowStart;
        if (elapsed >= WINDOW_NANOS) {
            attempts.clear();
            windowStart = now;
            elapsed = 0;
        }
        var addresses = attempts.computeIfAbsent(action, ignored -> new HashMap<>());
        Integer count = addresses.get(address);
        if ((count == null && addresses.size() >= MAX_ADDRESSES_PER_ACTION)
                || (count != null && count >= action.limit)) {
            long seconds = Math.ceilDiv(WINDOW_NANOS - elapsed, Duration.ofSeconds(1).toNanos());
            throw new RateLimitExceeded(seconds);
        }
        addresses.put(address, count == null ? 1 : count + 1);
    }

    private static class RateLimitExceeded extends ResponseStatusException {
        private final HttpHeaders headers = new HttpHeaders();

        RateLimitExceeded(long retryAfterSeconds) {
            super(HttpStatus.TOO_MANY_REQUESTS, "Too many authentication requests. Try again shortly.");
            headers.set(HttpHeaders.RETRY_AFTER, Long.toString(retryAfterSeconds));
            headers.setCacheControl("no-store");
        }

        @Override
        public HttpHeaders getHeaders() {
            return headers;
        }
    }
}
