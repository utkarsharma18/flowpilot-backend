package com.flowpilot.flowpilot_backend.workflow;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.flowpilot.flowpilot_backend.workflow.WorkflowNode.NodeType.*;
import static org.assertj.core.api.Assertions.assertThat;

class WorkflowGraphValidatorTests {
    private final UUID org = UUID.randomUUID();
    private final UUID version = UUID.randomUUID();
    private final WorkflowGraphValidator validator = new WorkflowGraphValidator(new NodeConfiguration(null));

    @Test
    void acceptsACompleteDecisionWithTwoTerminalOutcomes() {
        var start = node("start", START, Map.of());
        var decision = node("check", DECISION, Map.of("field", "request.amount", "operator", "GREATER_THAN", "value", 500));
        var accepted = node("accepted", END, Map.of("outcome", "COMPLETED"));
        var rejected = node("rejected", END, Map.of("outcome", "REJECTED"));

        var result = validator.validate(org, List.of(start, decision, accepted, rejected), List.of(
                edge("check", start, decision, null), edge("yes", decision, accepted, Map.of("outcome", "TRUE")),
                edge("no", decision, rejected, Map.of("outcome", "FALSE"))));
        assertThat(result.valid()).isTrue();
        assertThat(result.issues()).isEmpty();
    }

    @Test
    void reportsMissingStartAndEndAndRejectsAnEdgeWithAnUnknownEndpoint() {
        var task = node("task", TASK, Map.of());
        var missing = node("missing", END, Map.of());
        var result = validator.validate(org, List.of(task), List.of(edge("broken", task, missing, null)));

        assertThat(result.valid()).isFalse();
        assertThat(result.issues()).extracting(WorkflowGraphValidator.Issue::code)
                .contains("START_COUNT", "END_REQUIRED", "INVALID_EDGE_ENDPOINT", "INVALID_NODE_CONFIG", "OUTGOING_EDGE_COUNT");
    }

    @Test
    void detectsCyclesInDisconnectedComponentsAndNodesWithoutAnExit() {
        var start = node("start", START, Map.of());
        var end = node("end", END, Map.of());
        var isolated = node("isolated", TASK, Map.of());
        var result = validator.validate(org, List.of(start, end, isolated),
                List.of(edge("finish", start, end, null), edge("loop", isolated, isolated, null)));

        assertThat(result.issues()).extracting(WorkflowGraphValidator.Issue::code)
                .contains("CYCLE", "UNREACHABLE_NODE", "NO_PATH_TO_END");
    }

    @Test
    void checksNodeDegreesBranchOutcomesAndConfigurationTogether() {
        var start = node("start", START, Map.of());
        var approval = node("approval", APPROVAL, Map.of("requireComment", true));
        var decision = node("decision", DECISION, Map.of("field", "request.amount", "operator", "GREATER_THAN", "value", "high"));
        var end = node("end", END, Map.of("outcome", "UNKNOWN"));
        var result = validator.validate(org, List.of(start, approval, decision, end), List.of(
                edge("begin", start, approval, Map.of("outcome", "TRUE")),
                edge("approve", approval, decision, Map.of("outcome", "APPROVED")),
                edge("duplicate", approval, end, Map.of("outcome", "APPROVED")),
                edge("yes", decision, end, Map.of("outcome", "TRUE")), edge("restart", end, start, null)));

        assertThat(result.issues()).extracting(WorkflowGraphValidator.Issue::code)
                .contains("START_HAS_INCOMING_EDGE", "END_HAS_OUTGOING_EDGE", "INVALID_EDGE_CONDITION", "INVALID_BRANCH");
        assertThat(result.issues().stream().filter(issue -> issue.code().equals("BRANCH_OUTCOMES")))
                .extracting(WorkflowGraphValidator.Issue::nodeKey).containsExactly("approval", "decision");
        assertThat(result.issues().stream().filter(issue -> issue.code().equals("INVALID_NODE_CONFIG")))
                .extracting(WorkflowGraphValidator.Issue::nodeKey).containsExactly("approval", "decision", "end");
    }

    @Test
    void rejectsAnExclusivePathThatCanBypassItsParallelJoin() {
        var start = node("start", START, Map.of());
        var split = node("split", PARALLEL_SPLIT, Map.of("joinNodeKey", "join"));
        var decision = node("check", DECISION, Map.of("field", "input.ready", "operator", "IS_NOT_EMPTY"));
        var join = node("join", PARALLEL_JOIN, Map.of());
        var end = node("end", END, Map.of());
        var result = validator.validate(org, List.of(start, split, decision, join, end), List.of(
                edge("start", start, split, null), edge("straight", split, join, null),
                edge("branch", split, decision, null), edge("true", decision, join, Map.of("outcome", "TRUE")),
                edge("false", decision, end, Map.of("outcome", "FALSE")), edge("finish", join, end, null)));

        assertThat(result.issues()).extracting(WorkflowGraphValidator.Issue::code).contains("INVALID_PARALLEL_PATH");
    }

    @Test
    void rejectsAnUnpairedJoin() {
        var start = node("start", START, Map.of());
        var join = node("join", PARALLEL_JOIN, Map.of());
        var end = node("end", END, Map.of());
        var result = validator.validate(org, List.of(start, join, end),
                List.of(edge("start", start, join, null), edge("finish", join, end, null)));

        assertThat(result.issues()).extracting(WorkflowGraphValidator.Issue::code).contains("INVALID_PARALLEL_JOIN");
    }

    private WorkflowNodeService.Node node(String key, WorkflowNode.NodeType type, Map<String, Object> config) {
        return new WorkflowNodeService.Node(UUID.randomUUID(), version, key, type, key, config, null, null);
    }

    private WorkflowEdgeService.Edge edge(String key, WorkflowNodeService.Node source, WorkflowNodeService.Node target,
            Map<String, Object> condition) {
        return new WorkflowEdgeService.Edge(UUID.randomUUID(), version, key, source.id(), target.id(), null, condition);
    }
}
