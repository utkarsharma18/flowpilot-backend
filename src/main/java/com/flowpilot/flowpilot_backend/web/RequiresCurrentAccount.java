package com.flowpilot.flowpilot_backend.web;

import org.springframework.security.access.prepost.PreAuthorize;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@PreAuthorize("isAuthenticated() and "
        + "authentication instanceof T(org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken) "
        + "and authentication.token.subject == #accountId?.toString()")
public @interface RequiresCurrentAccount {
}
