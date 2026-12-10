package com.flowpilot.flowpilot_backend.workflow;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Component
class NodeConfiguration {
    private static final Set<String> TASK_FIELDS = Set.of("instructions", "dueInHours", "formSchema", "assignee", "reminderBeforeHours", "escalation");
    private static final Set<String> APPROVAL_FIELDS = Set.of("instructions", "dueInHours", "approver", "requireComment", "reminderBeforeHours", "escalation");
    private final JdbcClient jdbc;

    NodeConfiguration(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    void validate(UUID organizationId, WorkflowNode.NodeType type, Map<String, Object> config) {
        if (config == null || (type != WorkflowNode.NodeType.TASK && type != WorkflowNode.NodeType.APPROVAL)) {
            return;
        }
        boolean task = type == WorkflowNode.NodeType.TASK;
        Set<String> allowed = task ? TASK_FIELDS : APPROVAL_FIELDS;
        if (!allowed.containsAll(config.keySet())) {
            throw new InvalidConfiguration("The config contains a field unsupported by this node type.");
        }
        if (config.containsKey("instructions")
                && (!(config.get("instructions") instanceof String text) || text.length() > 2000)) {
            throw new InvalidConfiguration("config.instructions must be a string of at most 2000 characters.");
        }
        if (config.containsKey("dueInHours") && !validDueHours(config.get("dueInHours"))) {
            throw new InvalidConfiguration("config.dueInHours must be a whole number from 1 to 8760.");
        }
        validateSla(config);
        if (config.containsKey("formSchema") && !(config.get("formSchema") instanceof Map<?, ?>)) {
            throw new InvalidConfiguration("config.formSchema must be a JSON object.");
        }
        if (config.containsKey("requireComment") && !(config.get("requireComment") instanceof Boolean)) {
            throw new InvalidConfiguration("config.requireComment must be a boolean.");
        }
        String field = task ? "assignee" : "approver";
        if (config.containsKey(field)) {
            validateAssignment(organizationId, field, config.get(field));
        }
    }

    private void validateSla(Map<String, Object> config) {
        if (!config.containsKey("reminderBeforeHours") && !config.containsKey("escalation")) {
            return;
        }
        if (!validDueHours(config.get("dueInHours"))) {
            throw new InvalidConfiguration("Reminders and escalation require a due date.");
        }
        Object reminder = config.get("reminderBeforeHours");
        if (config.containsKey("reminderBeforeHours") && (!validDueHours(reminder)
                || ((Number) reminder).doubleValue() > ((Number) config.get("dueInHours")).doubleValue())) {
            throw new InvalidConfiguration("Reminder lead time must be a positive whole number of hours within the deadline.");
        }
        if (config.containsKey("escalation") && (!(config.get("escalation") instanceof Map<?, ?> rule)
                || !rule.keySet().equals(Set.of("afterOverdueHours", "role"))
                || !validHours(rule.get("afterOverdueHours"), 0)
                || !(rule.get("role") instanceof String role) || !Set.of("OWNER", "ADMIN").contains(role))) {
            throw new InvalidConfiguration("Escalation requires a delay of 0 to 8760 whole hours and an OWNER or ADMIN role.");
        }
    }

    void validateForGraph(UUID organizationId, WorkflowNode.NodeType type, Map<String, Object> config) {
        switch (type) {
            case TASK, APPROVAL -> {
                validate(organizationId, type, config);
                String assignment = type == WorkflowNode.NodeType.TASK ? "assignee" : "approver";
                if (!config.containsKey(assignment)) {
                    throw new InvalidConfiguration("config." + assignment + " is required.");
                }
            }
            case START -> {
                if (!Set.of("inputSchema").containsAll(config.keySet())
                        || (config.containsKey("inputSchema") && !(config.get("inputSchema") instanceof Map<?, ?>))) {
                    throw new InvalidConfiguration("START supports only an optional inputSchema JSON object.");
                }
            }
            case END -> {
                if (!Set.of("outcome").containsAll(config.keySet())
                        || (config.containsKey("outcome") && (!(config.get("outcome") instanceof String outcome)
                        || !Set.of("COMPLETED", "REJECTED", "CANCELLED").contains(outcome)))) {
                    throw new InvalidConfiguration("END supports only an optional COMPLETED, REJECTED, or CANCELLED outcome.");
                }
            }
            case DECISION -> validateDecision(config);
            case PARALLEL_SPLIT -> {
                if (!config.keySet().equals(Set.of("joinNodeKey"))
                        || !(config.get("joinNodeKey") instanceof String key) || key.isBlank()) {
                    throw new InvalidConfiguration("PARALLEL_SPLIT requires config.joinNodeKey.");
                }
            }
            case PARALLEL_JOIN -> {
                if (!config.isEmpty()) {
                    throw new InvalidConfiguration("PARALLEL_JOIN has no configuration fields.");
                }
            }
        }
    }

    private void validateDecision(Map<String, Object> config) {
        if (!Set.of("field", "operator", "value").containsAll(config.keySet())
                || !(config.get("field") instanceof String field) || field.length() > 200
                || !field.matches("[A-Za-z0-9_-]+(\\.[A-Za-z0-9_-]+)*")
                || !(config.get("operator") instanceof String operator)) {
            throw new InvalidConfiguration("DECISION requires an operator and a dot-separated field path.");
        }
        Object value = config.get("value");
        boolean valid = switch (operator) {
            case "EQUALS", "NOT_EQUALS" -> config.containsKey("value") && isScalar(value);
            case "GREATER_THAN", "GREATER_THAN_OR_EQUAL", "LESS_THAN", "LESS_THAN_OR_EQUAL" -> value instanceof Number;
            case "CONTAINS" -> value instanceof String;
            case "IN" -> value instanceof List<?> values && !values.isEmpty() && values.stream().allMatch(this::isScalar);
            case "IS_EMPTY", "IS_NOT_EMPTY" -> !config.containsKey("value");
            default -> false;
        };
        if (!valid) {
            throw new InvalidConfiguration("The decision operator is unsupported or its comparison value is invalid.");
        }
    }

    private boolean isScalar(Object value) {
        return value == null || value instanceof String || value instanceof Number || value instanceof Boolean;
    }

    private boolean validDueHours(Object value) {
        return validHours(value, 1);
    }

    private boolean validHours(Object value, int minimum) {
        if (!(value instanceof Number number) || !Double.isFinite(number.doubleValue())) {
            return false;
        }
        var hours = new BigDecimal(number.toString()).stripTrailingZeros();
        return hours.scale() <= 0 && hours.compareTo(BigDecimal.valueOf(minimum)) >= 0 && hours.compareTo(BigDecimal.valueOf(8760)) <= 0;
    }

    private void validateAssignment(UUID organizationId, String field, Object value) {
        if (!(value instanceof Map<?, ?> assignment) || !assignment.keySet().equals(Set.of("type", "id"))
                || !(assignment.get("type") instanceof String type)
                || !(assignment.get("id") instanceof String rawId) || !(type.equals("USER") || type.equals("TEAM"))) {
            throw new InvalidConfiguration("config." + field + " must contain a USER or TEAM type and a UUID id.");
        }
        UUID id;
        try {
            id = UUID.fromString(rawId);
        } catch (IllegalArgumentException exception) {
            throw new InvalidConfiguration("config." + field + ".id must be a UUID.");
        }
        String query = type.equals("USER") ? """
                SELECT EXISTS (SELECT 1 FROM organization_memberships AS membership
                    JOIN users AS account ON account.id = membership.user_id
                    WHERE membership.organization_id = :org AND membership.user_id = :id
                      AND membership.status = 'ACTIVE' AND account.status = 'ACTIVE')
                """ : "SELECT EXISTS (SELECT 1 FROM teams WHERE organization_id = :org AND id = :id)";
        if (!jdbc.sql(query).param("org", organizationId).param("id", id).query(Boolean.class).single()) {
            throw new InvalidConfiguration("The selected " + field + " is unavailable in this organization.");
        }
    }

    static class InvalidConfiguration extends RuntimeException {
        InvalidConfiguration(String message) {
            super(message);
        }
    }
}
