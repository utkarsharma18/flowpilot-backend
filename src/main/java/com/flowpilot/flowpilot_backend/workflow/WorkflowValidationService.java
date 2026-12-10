package com.flowpilot.flowpilot_backend.workflow;

import com.flowpilot.flowpilot_backend.web.RequiresCurrentAccount;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
@RequiresCurrentAccount
class WorkflowValidationService {
    private final WorkflowTemplateService templates;
    private final WorkflowNodeRepository nodes;
    private final WorkflowEdgeRepository edges;
    private final WorkflowGraphValidator validator;

    WorkflowValidationService(WorkflowTemplateService templates, WorkflowNodeRepository nodes,
                              WorkflowEdgeRepository edges, WorkflowGraphValidator validator) {
        this.templates = templates;
        this.nodes = nodes;
        this.edges = edges;
        this.validator = validator;
    }

    @Transactional
    public WorkflowGraphValidator.Result validate(UUID organizationId, UUID accountId, UUID templateId) {
        UUID draft = templates.draftVersionId(organizationId, accountId, templateId, false);
        return validator.validate(organizationId,
                nodes.findByTemplateVersionIdOrderByNodeKey(draft).stream().map(WorkflowNodeService::toResponse).toList(),
                edges.findByTemplateVersionIdOrderByEdgeKey(draft).stream().map(WorkflowEdgeService::toResponse).toList());
    }
}
