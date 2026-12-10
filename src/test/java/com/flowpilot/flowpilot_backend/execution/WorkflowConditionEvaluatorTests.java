package com.flowpilot.flowpilot_backend.execution;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkflowConditionEvaluatorTests {
    private final JsonMapper json = JsonMapper.builder().build();
    private final WorkflowConditionEvaluator evaluator = new WorkflowConditionEvaluator();

    @ParameterizedTest
    @CsvSource(value = {
            "input.amount | EQUALS | 10.0 | true",
            "input.amount | NOT_EQUALS | 11 | true",
            "amount | GREATER_THAN | 9 | true",
            "amount | GREATER_THAN_OR_EQUAL | 10 | true",
            "amount | LESS_THAN | 10 | false",
            "amount | LESS_THAN_OR_EQUAL | 10 | true",
            "input.label | CONTAINS | \"invoice\" | true",
            "tasks.first-step.accepted | IN | [false,true] | true",
            "amount | EQUALS | \"10\" | false",
            "missing | NOT_EQUALS | 10 | false"
    }, delimiter = '|')
    void evaluatesOnlyTypedJsonValues(String path, String operator, String value, boolean expected) {
        var condition = json.readTree("""
                {"field":"%s","operator":"%s","value":%s}
                """.formatted(path, operator, value));
        var context = json.readTree("""
                {"input":{"amount":10,"label":"invoice pending"},"tasks":{"first-step":{"accepted":true}}}
                """);

        assertThat(evaluator.matches(condition, context)).isEqualTo(expected);
    }

    @Test
    void handlesMissingFieldsAndRejectsUnsupportedOperators() {
        var context = json.readTree("{\"input\":{\"amount\":0,\"empty\":[]}}");
        assertThat(evaluator.matches(json.readTree("{\"field\":\"missing\",\"operator\":\"IS_EMPTY\"}"), context)).isTrue();
        assertThat(evaluator.matches(json.readTree("{\"field\":\"empty\",\"operator\":\"IS_NOT_EMPTY\"}"), context)).isFalse();
        assertThat(evaluator.matches(json.readTree("{\"field\":\"amount\",\"operator\":\"IS_NOT_EMPTY\"}"), context)).isTrue();
        assertThatThrownBy(() -> evaluator.matches(json.readTree("{\"field\":\"amount\",\"operator\":\"EVAL\"}"), context))
                .isInstanceOf(WorkflowExecutionService.Conflict.class);
    }
}
