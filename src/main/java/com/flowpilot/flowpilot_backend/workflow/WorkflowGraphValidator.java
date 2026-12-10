package com.flowpilot.flowpilot_backend.workflow;

import org.springframework.stereotype.Component;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Component
class WorkflowGraphValidator {
    private final NodeConfiguration configuration;

    WorkflowGraphValidator(NodeConfiguration configuration) {
        this.configuration = configuration;
    }

    Result validate(UUID organizationId, List<WorkflowNodeService.Node> nodes, List<WorkflowEdgeService.Edge> edges) {
        var issues = new ArrayList<Issue>();
        var outgoing = new LinkedHashMap<UUID, List<WorkflowEdgeService.Edge>>();
        var incoming = new LinkedHashMap<UUID, List<WorkflowEdgeService.Edge>>();
        var starts = new ArrayList<UUID>();
        var ends = new ArrayList<UUID>();
        for (var node : nodes) {
            outgoing.put(node.id(), new ArrayList<>());
            incoming.put(node.id(), new ArrayList<>());
            if (node.nodeType() == WorkflowNode.NodeType.START) {
                starts.add(node.id());
            } else if (node.nodeType() == WorkflowNode.NodeType.END) {
                ends.add(node.id());
            }
        }
        for (var edge : edges) {
            if (!outgoing.containsKey(edge.sourceNodeId()) || !incoming.containsKey(edge.targetNodeId())) {
                issues.add(new Issue("INVALID_EDGE_ENDPOINT", null, edge.edgeKey(), "Both endpoints must be in the draft."));
                continue;
            }
            outgoing.get(edge.sourceNodeId()).add(edge);
            incoming.get(edge.targetNodeId()).add(edge);
        }

        if (starts.size() != 1) {
            issues.add(new Issue("START_COUNT", null, null, "Exactly one START node is required."));
        }
        if (ends.isEmpty()) {
            issues.add(new Issue("END_REQUIRED", null, null, "At least one END node is required."));
        }
        var order = topologicalOrder(outgoing, incoming);
        if (order.size() != nodes.size()) {
            issues.add(new Issue("CYCLE", null, null, "Workflow drafts must not contain cycles."));
        }

        Set<UUID> reachable = reachableFrom(starts, outgoing, false);
        Set<UUID> canReachEnd = reachableFrom(ends, incoming, true);
        for (var node : nodes) {
            if (starts.size() == 1 && !reachable.contains(node.id())) {
                issues.add(nodeIssue("UNREACHABLE_NODE", node, "The node cannot be reached from START."));
            }
            if (!ends.isEmpty() && !canReachEnd.contains(node.id())) {
                issues.add(nodeIssue("NO_PATH_TO_END", node, "The node has no path to an END node."));
            }
            if (node.nodeType() == WorkflowNode.NodeType.START && !incoming.get(node.id()).isEmpty()) {
                issues.add(nodeIssue("START_HAS_INCOMING_EDGE", node, "A START node cannot have incoming edges."));
            }
            try {
                configuration.validateForGraph(organizationId, node.nodeType(), node.config());
            } catch (NodeConfiguration.InvalidConfiguration exception) {
                issues.add(nodeIssue("INVALID_NODE_CONFIG", node, exception.getMessage()));
            }
            validateTransitions(node, outgoing.get(node.id()), issues);
        }
        if (issues.isEmpty()) {
            validateParallelScopes(nodes, order, incoming, outgoing, issues);
        }
        return new Result(issues.isEmpty(), List.copyOf(issues));
    }

    private void validateTransitions(WorkflowNodeService.Node node, List<WorkflowEdgeService.Edge> edges, List<Issue> issues) {
        switch (node.nodeType()) {
            case END -> {
                if (!edges.isEmpty()) {
                    issues.add(nodeIssue("END_HAS_OUTGOING_EDGE", node, "An END node cannot have outgoing edges."));
                }
            }
            case START, TASK, PARALLEL_JOIN, PARALLEL_SPLIT -> {
                if (node.nodeType() == WorkflowNode.NodeType.PARALLEL_SPLIT) {
                    if (edges.size() < 2 || edges.stream().map(WorkflowEdgeService.Edge::targetNodeId).distinct().count()
                            != edges.size()) {
                        issues.add(nodeIssue("OUTGOING_EDGE_COUNT", node,
                                "A parallel split requires at least two distinct outgoing targets."));
                    }
                } else if (edges.size() != 1) {
                    issues.add(nodeIssue("OUTGOING_EDGE_COUNT", node, "This node requires exactly one outgoing edge."));
                }
                for (var edge : edges) {
                    if (edge.condition() != null) {
                        issues.add(new Issue("INVALID_EDGE_CONDITION", node.nodeKey(), edge.edgeKey(),
                                "This transition must be unconditional."));
                    }
                }
            }
            case APPROVAL -> validateBranches(node, edges, Set.of("APPROVED", "REJECTED"), issues);
            case DECISION -> validateBranches(node, edges, Set.of("TRUE", "FALSE"), issues);
        }
    }

    private void validateBranches(WorkflowNodeService.Node node, List<WorkflowEdgeService.Edge> edges,
            Set<String> expected, List<Issue> issues) {
        var seen = new HashSet<String>();
        for (var edge : edges) {
            var condition = edge.condition();
            if (condition == null || condition.size() != 1 || !(condition.get("outcome") instanceof String outcome)
                    || !expected.contains(outcome) || !seen.add(outcome)) {
                issues.add(new Issue("INVALID_BRANCH", node.nodeKey(), edge.edgeKey(),
                        "The edge must identify one allowed outcome that is unique among outgoing edges."));
            }
        }
        if (edges.size() != expected.size() || !seen.equals(expected)) {
            issues.add(nodeIssue("BRANCH_OUTCOMES", node,
                    "Provide one outgoing edge for each outcome: " + String.join(", ", expected.stream().sorted().toList()) + "."));
        }
    }

    private Set<UUID> reachableFrom(Collection<UUID> seeds, Map<UUID, List<WorkflowEdgeService.Edge>> adjacency,
            boolean reverse) {
        var visited = new HashSet<>(seeds);
        var pending = new ArrayDeque<>(seeds);
        while (!pending.isEmpty()) {
            for (var edge : adjacency.get(pending.removeFirst())) {
                UUID next = reverse ? edge.sourceNodeId() : edge.targetNodeId();
                if (visited.add(next)) {
                    pending.addLast(next);
                }
            }
        }
        return visited;
    }

    private List<UUID> topologicalOrder(Map<UUID, List<WorkflowEdgeService.Edge>> outgoing,
            Map<UUID, List<WorkflowEdgeService.Edge>> incoming) {
        var pending = new ArrayDeque<UUID>();
        var remaining = new HashMap<UUID, Integer>();
        incoming.forEach((nodeId, edges) -> {
            remaining.put(nodeId, edges.size());
            if (edges.isEmpty()) {
                pending.addLast(nodeId);
            }
        });
        var order = new ArrayList<UUID>();
        while (!pending.isEmpty()) {
            UUID nodeId = pending.removeFirst();
            order.add(nodeId);
            for (var edge : outgoing.get(nodeId)) {
                if (remaining.merge(edge.targetNodeId(), -1, Integer::sum) == 0) {
                    pending.addLast(edge.targetNodeId());
                }
            }
        }
        return order;
    }

    private void validateParallelScopes(List<WorkflowNodeService.Node> nodes, List<UUID> order,
            Map<UUID, List<WorkflowEdgeService.Edge>> incoming, Map<UUID, List<WorkflowEdgeService.Edge>> outgoing,
            List<Issue> issues) {
        var byId = new HashMap<UUID, WorkflowNodeService.Node>();
        var byKey = new HashMap<String, WorkflowNodeService.Node>();
        var splitForJoin = new HashMap<UUID, UUID>();
        for (var node : nodes) {
            byId.put(node.id(), node);
            byKey.put(node.nodeKey(), node);
        }
        for (var node : nodes) {
            if (node.nodeType() == WorkflowNode.NodeType.PARALLEL_SPLIT) {
                var join = byKey.get(node.config().get("joinNodeKey"));
                if (join == null || join.nodeType() != WorkflowNode.NodeType.PARALLEL_JOIN
                        || splitForJoin.putIfAbsent(join.id(), node.id()) != null) {
                    issues.add(nodeIssue("INVALID_PARALLEL_PAIR", node, "A split must name its own parallel join."));
                    return;
                }
            }
        }

        // Every edge carries the stack of parallel branches it belongs to.
        var scopes = new HashMap<UUID, Scope>();
        for (UUID id : order) {
            var node = byId.get(id);
            var arrivals = incoming.get(id).stream().map(edge -> scopes.get(edge.id())).toList();
            Scope scope = arrivals.isEmpty() ? null : arrivals.getFirst();
            if (node.nodeType() == WorkflowNode.NodeType.PARALLEL_JOIN) {
                UUID split = splitForJoin.get(id);
                if (split == null || !validJoin(arrivals, split, outgoing.get(split).size())) {
                    issues.add(nodeIssue("INVALID_PARALLEL_JOIN", node,
                            "A join must receive every branch of its split within the same enclosing branch."));
                    return;
                }
                scope = scope.outer();
            } else if (arrivals.stream().distinct().count() > 1
                    || (node.nodeType() == WorkflowNode.NodeType.END && scope != null)) {
                issues.add(nodeIssue("INVALID_PARALLEL_PATH", node,
                        "Parallel branches must pass through their matching join before merging or ending."));
                return;
            }
            for (var edge : outgoing.get(id)) {
                scopes.put(edge.id(), node.nodeType() == WorkflowNode.NodeType.PARALLEL_SPLIT
                        ? new Scope(id, edge.id(), scope) : scope);
            }
        }
    }

    private boolean validJoin(List<Scope> arrivals, UUID split, int branchCount) {
        if (arrivals.isEmpty() || arrivals.stream().anyMatch(scope -> scope == null || !split.equals(scope.split()))) {
            return false;
        }
        return arrivals.stream().map(Scope::outer).distinct().count() == 1
                && arrivals.stream().map(Scope::branch).distinct().count() == branchCount;
    }

    private record Scope(UUID split, UUID branch, Scope outer) {
    }

    private Issue nodeIssue(String code, WorkflowNodeService.Node node, String message) {
        return new Issue(code, node.nodeKey(), null, message);
    }

    record Issue(String code, String nodeKey, String edgeKey, String message) {
    }

    record Result(boolean valid, List<Issue> issues) {
    }
}
