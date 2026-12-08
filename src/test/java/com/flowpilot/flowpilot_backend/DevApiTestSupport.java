package com.flowpilot.flowpilot_backend;

import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.security.SecureRandom;
import java.util.Base64;

public abstract class DevApiTestSupport {
    @DynamicPropertySource
    static void jwtKey(DynamicPropertyRegistry registry) {
        byte[] key = new byte[32];
        new SecureRandom().nextBytes(key);
        String encodedKey = Base64.getEncoder().encodeToString(key);
        registry.add("FLOWPILOT_JWT_SECRET", () -> encodedKey);
    }
}
