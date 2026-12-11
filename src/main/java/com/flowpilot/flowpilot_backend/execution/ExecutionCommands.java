package com.flowpilot.flowpilot_backend.execution;

import com.flowpilot.flowpilot_backend.web.RequiresCurrentAccount;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.util.UUID;
import java.util.function.Supplier;

@Service
@RequiresCurrentAccount
class ExecutionCommands {
    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final WorkflowExecutionService execution;

    ExecutionCommands(JdbcClient jdbc, JsonMapper json, WorkflowExecutionService execution) {
        this.jdbc = jdbc;
        this.json = json;
        this.execution = execution;
    }

    @Transactional
    public <T> T run(UUID org, UUID accountId, String key, String command, Object request,
                     Class<T> responseType, Supplier<T> operation) {
        return run(org, accountId, key, command, request, responseType, operation, () -> {});
    }

    @Transactional
    public <T> T run(UUID org, UUID accountId, String key, String command, Object request,
                     Class<T> responseType, Supplier<T> operation, Runnable authorizeReplay) {
        if (key == null) {
            return operation.get();
        }
        execution.requireAccess(org, accountId);
        String body = json.writeValueAsString(request);
        int reserved = receipt("""
                INSERT INTO workflow_command_receipts (organization_id, account_id, idempotency_key, command, request_body)
                VALUES (:org, :actor, :key, :command, CAST(:body AS jsonb)) ON CONFLICT DO NOTHING
                """, org, accountId, key).param("command", command).param("body", body).update();
        if (reserved == 0) {
            String previous = receipt("""
                    SELECT response_body FROM workflow_command_receipts
                    WHERE organization_id = :org AND account_id = :actor AND idempotency_key = :key
                      AND command = :command AND request_body = CAST(:body AS jsonb)
                    """, org, accountId, key).param("command", command).param("body", body).query(String.class)
                    .optional().orElseThrow(() -> new WorkflowExecutionService.Conflict(
                            "This idempotency key was already used for a different request."));
            authorizeReplay.run();
            return json.readValue(previous, responseType);
        }
        T result = operation.get();
        receipt("""
                UPDATE workflow_command_receipts SET response_body = :response
                WHERE organization_id = :org AND account_id = :actor AND idempotency_key = :key
                """, org, accountId, key).param("response", json.writeValueAsString(result)).update();
        return result;
    }

    private JdbcClient.StatementSpec receipt(String sql, UUID org, UUID actor, String key) {
        return jdbc.sql(sql).param("org", org).param("actor", actor).param("key", key);
    }
}
