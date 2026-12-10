package com.flowpilot.flowpilot_backend.execution;

import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

@Component
class WorkflowConditionEvaluator {
    boolean matches(JsonNode config, JsonNode context) {
        String path = config.path("field").asText("");
        String operator = config.path("operator").asText("");
        if (path.length() > 200 || !path.matches("[A-Za-z0-9_-]+(\\.[A-Za-z0-9_-]+)*")) {
            throw invalidCondition();
        }
        JsonNode actual = context;
        if (!path.equals("input") && !path.startsWith("input.") && !path.equals("tasks") && !path.startsWith("tasks.")) {
            actual = context.path("input");
        }
        for (String segment : path.split("\\.")) {
            actual = actual.path(segment);
        }
        JsonNode expected = config.path("value");
        return switch (operator) {
            case "EQUALS", "NOT_EQUALS" -> {
                if (!scalar(expected)) { throw invalidCondition(); }
                yield !actual.isMissingNode() && (equal(actual, expected) == operator.equals("EQUALS"));
            }
            case "GREATER_THAN", "GREATER_THAN_OR_EQUAL", "LESS_THAN", "LESS_THAN_OR_EQUAL" -> {
                if (!expected.isNumber()) { throw invalidCondition(); }
                yield actual.isNumber() && numeric(actual, expected, operator);
            }
            case "CONTAINS" -> {
                if (!expected.isString()) { throw invalidCondition(); }
                yield actual.isString() && actual.asText().contains(expected.asText());
            }
            case "IN" -> {
                if (!expected.isArray() || expected.isEmpty()) { throw invalidCondition(); }
                boolean found = false;
                for (JsonNode value : expected) {
                    if (!scalar(value)) { throw invalidCondition(); }
                    found |= equal(actual, value);
                }
                yield found;
            }
            case "IS_EMPTY", "IS_NOT_EMPTY" -> {
                if (!expected.isMissingNode()) { throw invalidCondition(); }
                boolean empty = actual.isMissingNode() || actual.isNull()
                        || (actual.isString() && actual.asText().isEmpty())
                        || ((actual.isArray() || actual.isObject()) && actual.isEmpty());
                yield empty == operator.equals("IS_EMPTY");
            }
            default -> throw invalidCondition();
        };
    }

    private boolean scalar(JsonNode value) {
        return value.isNull() || value.isBoolean() || value.isNumber() || value.isString();
    }

    private boolean equal(JsonNode actual, JsonNode expected) {
        if (actual.isNumber() && expected.isNumber()) {
            return actual.decimalValue().compareTo(expected.decimalValue()) == 0;
        }
        return actual.equals(expected);
    }

    private boolean numeric(JsonNode actual, JsonNode expected, String operator) {
        int order = actual.decimalValue().compareTo(expected.decimalValue());
        return switch (operator) {
            case "GREATER_THAN" -> order > 0;
            case "GREATER_THAN_OR_EQUAL" -> order >= 0;
            case "LESS_THAN" -> order < 0;
            case "LESS_THAN_OR_EQUAL" -> order <= 0;
            default -> throw invalidCondition();
        };
    }

    private WorkflowExecutionService.Conflict invalidCondition() {
        return new WorkflowExecutionService.EngineFailure("The published decision has an invalid condition.");
    }
}
