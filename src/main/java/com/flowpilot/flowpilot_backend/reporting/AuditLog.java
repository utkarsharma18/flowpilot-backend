package com.flowpilot.flowpilot_backend.reporting;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import java.util.UUID;

@Component
public class AuditLog {
    private final JdbcClient jdbc;

    AuditLog(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void append(UUID org, UUID actor, String event, String resource, UUID id) {
        jdbc.sql("""
                INSERT INTO organization_audit_events (organization_id, actor_id, event_type, resource_type, resource_id)
                VALUES (:org, :actor, :event, :resource, :id)
                """).param("org", org).param("actor", actor).param("event", event)
                .param("resource", resource).param("id", id).update();
    }
}

