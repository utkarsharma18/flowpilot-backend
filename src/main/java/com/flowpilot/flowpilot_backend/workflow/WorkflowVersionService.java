package com.flowpilot.flowpilot_backend.workflow;

import com.flowpilot.flowpilot_backend.reporting.AuditLog;
import com.flowpilot.flowpilot_backend.web.RequiresCurrentAccount;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

@Service
@RequiresCurrentAccount
class WorkflowVersionService {
    private final WorkflowTemplateService templates;
    private final WorkflowValidationService validation;
    private final JdbcClient jdbc;
    private final AuditLog audit;
    private final JsonMapper json;

    WorkflowVersionService(WorkflowTemplateService templates, WorkflowValidationService validation, JdbcClient jdbc, JsonMapper json, AuditLog audit) {
        this.templates = templates;
        this.validation = validation;
        this.jdbc = jdbc;
        this.audit = audit;
        this.json = json;
    }

    @Transactional
    public VersionDetail publish(UUID organizationId, UUID accountId, UUID templateId) {
        UUID draft = templates.draftVersionId(organizationId, accountId, templateId, true);
        jdbc.sql("SELECT id FROM workflow_template_versions WHERE id = :id AND status = 'DRAFT' FOR UPDATE")
                .param("id", draft).query(UUID.class).optional()
                .orElseThrow(WorkflowTemplateService.TemplateConflict::new);

        var result = validation.validate(organizationId, accountId, templateId);
        if (!result.valid()) {
            throw new InvalidDraft(result.issues());
        }
        jdbc.sql("""
                UPDATE workflow_template_versions AS v
                SET status = 'PUBLISHED', published_by = :account, published_at = CURRENT_TIMESTAMP,
                    definition_json = jsonb_build_object(
                        'name', t.name, 'description', t.description, 'category', t.category,
                        'nodes', COALESCE((SELECT jsonb_agg(jsonb_build_object(
                            'id', n.id, 'nodeKey', n.node_key, 'nodeType', n.node_type, 'name', n.name,
                            'config', n.config_json, 'positionX', n.position_x, 'positionY', n.position_y
                        ) ORDER BY n.node_key) FROM workflow_nodes AS n WHERE n.template_version_id = v.id), '[]'::jsonb),
                        'edges', COALESCE((SELECT jsonb_agg(jsonb_build_object(
                            'id', e.id, 'edgeKey', e.edge_key, 'sourceNodeId', e.source_node_id,
                            'targetNodeId', e.target_node_id, 'label', e.label, 'condition', e.condition_json
                        ) ORDER BY e.edge_key) FROM workflow_edges AS e WHERE e.template_version_id = v.id), '[]'::jsonb)
                    )
                FROM workflow_templates AS t
                WHERE v.id = :draft AND v.template_id = t.id AND t.organization_id = :org
                """).param("account", accountId).param("draft", draft).param("org", organizationId).update();
        jdbc.sql("UPDATE workflow_templates SET status = 'PUBLISHED', updated_at = CURRENT_TIMESTAMP WHERE id = :id")
                .param("id", templateId).update();
        audit.append(organizationId, accountId, "WORKFLOW_VERSION_PUBLISHED", "WORKFLOW_TEMPLATE", templateId);
        return findVersion(templateId, draft);
    }

    @Transactional
    public VersionDetail createDraft(UUID organizationId, UUID accountId, UUID templateId) {
        var template = templates.getWithAccess(organizationId, accountId, templateId, true);
        if (!"PUBLISHED".equals(template.status()) || template.draftVersionId() != null) {
            throw new WorkflowTemplateService.TemplateConflict();
        }
        var previous = jdbc.sql("""
                SELECT id, template_id, version_number, status, created_at, published_at, published_by
                FROM workflow_template_versions WHERE template_id = :template AND status = 'PUBLISHED'
                ORDER BY version_number DESC LIMIT 1
                """).param("template", templateId).query(WorkflowVersionService::readVersion).optional()
                .orElseThrow(WorkflowTemplateService.TemplateConflict::new);
        UUID draft = UUID.randomUUID();
        jdbc.sql("INSERT INTO workflow_template_versions (id, template_id, version_number) VALUES (:id, :template, :number)")
                .param("id", draft).param("template", templateId).param("number", previous.versionNumber() + 1).update();
        jdbc.sql("""
                INSERT INTO workflow_nodes (id, template_version_id, node_key, node_type, name, config_json, position_x, position_y)
                SELECT gen_random_uuid(), :draft, node_key, node_type, name, config_json, position_x, position_y
                FROM workflow_nodes WHERE template_version_id = :previous
                """).param("draft", draft).param("previous", previous.id()).update();
        jdbc.sql("""
                INSERT INTO workflow_edges (id, template_version_id, edge_key, source_node_id, target_node_id, label, condition_json)
                SELECT gen_random_uuid(), :draft, e.edge_key, new_source.id, new_target.id, e.label, e.condition_json
                FROM workflow_edges AS e
                JOIN workflow_nodes AS old_source ON old_source.id = e.source_node_id
                JOIN workflow_nodes AS old_target ON old_target.id = e.target_node_id
                JOIN workflow_nodes AS new_source ON new_source.template_version_id = :draft AND new_source.node_key = old_source.node_key
                JOIN workflow_nodes AS new_target ON new_target.template_version_id = :draft AND new_target.node_key = old_target.node_key
                WHERE e.template_version_id = :previous
                """).param("draft", draft).param("previous", previous.id()).update();
        audit.append(organizationId, accountId, "WORKFLOW_DRAFT_CREATED", "WORKFLOW_TEMPLATE", templateId);
        return findVersion(templateId, draft);
    }

    @Transactional
    public VersionPage list(UUID organizationId, UUID accountId, UUID templateId, int page, int size) {
        templates.getWithAccess(organizationId, accountId, templateId, false);
        var items = jdbc.sql("""
                SELECT id, template_id, version_number, status, created_at, published_at, published_by
                FROM workflow_template_versions WHERE template_id = :id
                ORDER BY version_number DESC LIMIT :size OFFSET :offset
                """).param("id", templateId).param("size", size).param("offset", (long) page * size)
                .query(WorkflowVersionService::readVersion).list();
        long total = jdbc.sql("SELECT count(*) FROM workflow_template_versions WHERE template_id = :id")
                .param("id", templateId).query(Long.class).single();
        return new VersionPage(items, page, size, total, Math.ceilDiv(total, size));
    }

    @Transactional
    public VersionDetail get(UUID organizationId, UUID accountId, UUID templateId, UUID versionId) {
        templates.getWithAccess(organizationId, accountId, templateId, false);
        return findVersion(templateId, versionId);
    }

    private VersionDetail findVersion(UUID templateId, UUID versionId) {
        return jdbc.sql("SELECT * FROM workflow_template_versions WHERE template_id = :template AND id = :version")
                .param("template", templateId).param("version", versionId)
                .query((row, index) -> {
                    String definition = row.getString("definition_json");
                    return new VersionDetail(readVersion(row, index), definition == null ? null : json.readTree(definition));
                }).optional().orElseThrow(WorkflowTemplateService.TemplateNotFound::new);
    }

    private static Version readVersion(ResultSet row, int index) throws SQLException {
        return new Version(row.getObject("id", UUID.class), row.getObject("template_id", UUID.class),
                row.getInt("version_number"), row.getString("status"), row.getObject("created_at", OffsetDateTime.class),
                row.getObject("published_at", OffsetDateTime.class), row.getObject("published_by", UUID.class));
    }

    record Version(UUID id, UUID templateId, int versionNumber, String status, OffsetDateTime createdAt,
                   OffsetDateTime publishedAt, UUID publishedBy) {
    }

    record VersionDetail(Version version, JsonNode definition) {
    }

    record VersionPage(List<Version> items, int page, int size, long totalElements, long totalPages) {
    }

    static class InvalidDraft extends RuntimeException {
        private final List<WorkflowGraphValidator.Issue> issues;

        InvalidDraft(List<WorkflowGraphValidator.Issue> issues) {
            this.issues = issues;
        }

        List<WorkflowGraphValidator.Issue> issues() {
            return issues;
        }
    }
}
