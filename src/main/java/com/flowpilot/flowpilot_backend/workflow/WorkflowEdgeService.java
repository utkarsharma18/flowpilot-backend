package com.flowpilot.flowpilot_backend.workflow;

import com.flowpilot.flowpilot_backend.web.RequiresCurrentAccount;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
@RequiresCurrentAccount
class WorkflowEdgeService {
    private final WorkflowTemplateService templates;
    private final WorkflowEdgeRepository edges;
    private final WorkflowNodeRepository nodes;

    WorkflowEdgeService(WorkflowTemplateService templates, WorkflowEdgeRepository edges, WorkflowNodeRepository nodes) {
        this.templates = templates;
        this.edges = edges;
        this.nodes = nodes;
    }

    @Transactional
    public Edge create(UUID organizationId, UUID accountId, UUID templateId, String key, EdgeFields fields) {
        UUID draft = templates.draftVersionId(organizationId, accountId, templateId, true);
        requireEndpoints(draft, fields);
        if (edges.existsByTemplateVersionIdAndEdgeKey(draft, key)) {
            throw new DuplicateEdgeKey();
        }
        return toResponse(edges.save(new WorkflowEdge(draft, key, fields.sourceNodeId(), fields.targetNodeId(),
                fields.label(), fields.condition())));
    }

    @Transactional
    public EdgePage list(UUID organizationId, UUID accountId, UUID templateId, int page, int size) {
        UUID draft = templates.draftVersionId(organizationId, accountId, templateId, false);
        var result = edges.findByTemplateVersionId(draft, PageRequest.of(page, size, Sort.by("edgeKey", "id")));
        return new EdgePage(result.map(WorkflowEdgeService::toResponse).getContent(), page, size,
                result.getTotalElements(), result.getTotalPages());
    }

    @Transactional
    public Edge get(UUID organizationId, UUID accountId, UUID templateId, UUID edgeId) {
        return toResponse(findEdge(templates.draftVersionId(organizationId, accountId, templateId, false), edgeId));
    }

    @Transactional
    public Edge replace(UUID organizationId, UUID accountId, UUID templateId, UUID edgeId, EdgeFields fields) {
        UUID draft = templates.draftVersionId(organizationId, accountId, templateId, true);
        var edge = findEdge(draft, edgeId);
        requireEndpoints(draft, fields);
        edge.replace(fields.sourceNodeId(), fields.targetNodeId(), fields.label(), fields.condition());
        return toResponse(edge);
    }

    @Transactional
    public void delete(UUID organizationId, UUID accountId, UUID templateId, UUID edgeId) {
        UUID draft = templates.draftVersionId(organizationId, accountId, templateId, true);
        edges.delete(findEdge(draft, edgeId));
    }

    private WorkflowEdge findEdge(UUID draft, UUID edgeId) {
        return edges.findByTemplateVersionIdAndId(draft, edgeId)
                .orElseThrow(WorkflowTemplateService.TemplateNotFound::new);
    }

    private void requireEndpoints(UUID draft, EdgeFields fields) {
        if (!nodes.existsByTemplateVersionIdAndId(draft, fields.sourceNodeId())
                || !nodes.existsByTemplateVersionIdAndId(draft, fields.targetNodeId())) {
            throw new WorkflowTemplateService.TemplateNotFound();
        }
    }

    static Edge toResponse(WorkflowEdge edge) {
        return new Edge(edge.id(), edge.versionId(), edge.key(), edge.source(), edge.target(), edge.label(), edge.condition());
    }

    record EdgeFields(UUID sourceNodeId, UUID targetNodeId, String label, Map<String, Object> condition) {
    }

    record Edge(UUID id, UUID templateVersionId, String edgeKey, UUID sourceNodeId, UUID targetNodeId,
                String label, Map<String, Object> condition) {
    }

    record EdgePage(List<Edge> items, int page, int size, long totalElements, int totalPages) {
    }

    static class DuplicateEdgeKey extends RuntimeException {
    }
}
