package com.flowpilot.flowpilot_backend.workflow;

import com.flowpilot.flowpilot_backend.web.RequiresCurrentAccount;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
@RequiresCurrentAccount
class WorkflowNodeService {
    private final WorkflowTemplateService templates;
    private final WorkflowNodeRepository nodes;
    private final JdbcClient jdbc;
    private final NodeConfiguration configuration;

    WorkflowNodeService(WorkflowTemplateService templates, WorkflowNodeRepository nodes, JdbcClient jdbc,
                        NodeConfiguration configuration) {
        this.templates = templates;
        this.nodes = nodes;
        this.jdbc = jdbc;
        this.configuration = configuration;
    }

    @Transactional
    public Node create(UUID organizationId, UUID accountId, UUID templateId, String key, NodeFields fields) {
        UUID draft = templates.draftVersionId(organizationId, accountId, templateId, true);
        configuration.validate(organizationId, fields.nodeType(), fields.config());
        if (nodes.existsByTemplateVersionIdAndNodeKey(draft, key)) {
            throw new NodeConflict("The draft already has a node with this key.");
        }
        var node = new WorkflowNode(draft, key, fields.nodeType(), fields.name(), fields.config(),
                fields.positionX(), fields.positionY());
        return toResponse(nodes.save(node));
    }

    @Transactional
    public NodePage list(UUID organizationId, UUID accountId, UUID templateId, int page, int size) {
        UUID draft = templates.draftVersionId(organizationId, accountId, templateId, false);
        var result = nodes.findByTemplateVersionId(draft, PageRequest.of(page, size, Sort.by("nodeKey", "id")));
        return new NodePage(result.map(WorkflowNodeService::toResponse).getContent(), page, size,
                result.getTotalElements(), result.getTotalPages());
    }

    @Transactional
    public Node get(UUID organizationId, UUID accountId, UUID templateId, UUID nodeId) {
        return toResponse(findNode(templates.draftVersionId(organizationId, accountId, templateId, false), nodeId));
    }

    @Transactional
    public Node update(UUID organizationId, UUID accountId, UUID templateId, UUID nodeId, NodeFields fields) {
        UUID draft = templates.draftVersionId(organizationId, accountId, templateId, true);
        var node = findNode(draft, nodeId);
        if (fields.nodeType() != null || fields.config() != null) {
            configuration.validate(organizationId, fields.nodeType() == null ? node.type() : fields.nodeType(),
                    fields.config() == null ? node.config() : fields.config());
        }
        node.update(fields.nodeType(), fields.name(), fields.config(), fields.positionX(), fields.positionY());
        return toResponse(node);
    }

    @Transactional
    public void delete(UUID organizationId, UUID accountId, UUID templateId, UUID nodeId) {
        UUID draft = templates.draftVersionId(organizationId, accountId, templateId, true);
        var node = findNode(draft, nodeId);
        boolean connected = jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM workflow_edges WHERE template_version_id = :draft
                    AND (source_node_id = :node OR target_node_id = :node))
                """).param("draft", draft).param("node", nodeId).query(Boolean.class).single();
        if (connected) {
            throw new NodeConflict("Remove the connected edges before deleting this node.");
        }
        nodes.delete(node);
    }

    private WorkflowNode findNode(UUID draft, UUID nodeId) {
        return nodes.findByTemplateVersionIdAndId(draft, nodeId)
                .orElseThrow(WorkflowTemplateService.TemplateNotFound::new);
    }

    static Node toResponse(WorkflowNode node) {
        return new Node(node.id(), node.versionId(), node.key(), node.type(), node.name(), node.config(), node.x(), node.y());
    }

    record NodeFields(WorkflowNode.NodeType nodeType, String name, Map<String, Object> config,
                      BigDecimal positionX, BigDecimal positionY) {
    }

    record Node(UUID id, UUID templateVersionId, String nodeKey, WorkflowNode.NodeType nodeType, String name,
                Map<String, Object> config, BigDecimal positionX, BigDecimal positionY) {
    }

    record NodePage(List<Node> items, int page, int size, long totalElements, int totalPages) {
    }

    static class NodeConflict extends RuntimeException {
        NodeConflict(String message) {
            super(message);
        }
    }
}
