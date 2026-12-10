package com.flowpilot.flowpilot_backend.workflow;

import com.flowpilot.flowpilot_backend.organization.OrganizationAccess;
import com.flowpilot.flowpilot_backend.web.RequiresCurrentAccount;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;

@Service
@RequiresCurrentAccount
class WorkflowTemplateService {
    private final JdbcClient jdbc;
    private final OrganizationAccess access;

    WorkflowTemplateService(JdbcClient jdbc, OrganizationAccess access) {
        this.jdbc = jdbc;
        this.access = access;
    }

    @Transactional
    public Template create(UUID organizationId, UUID accountId, String name, String description, String category) {
        requireAccess(organizationId, accountId, true);
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO workflow_templates (id, organization_id, name, description, category, created_by)
                VALUES (:id, :org, :name, :description, :category, :creator)
                """).param("id", id).param("org", organizationId).param("name", name)
                .param("description", description).param("category", category).param("creator", accountId).update();
        jdbc.sql("INSERT INTO workflow_template_versions (id, template_id, version_number) VALUES (:draft, :id, 1)")
                .param("draft", UUID.randomUUID()).param("id", id).update();
        return findTemplate(organizationId, id);
    }

    @Transactional
    public TemplatePage list(UUID organizationId, UUID accountId, int page, int size) {
        requireAccess(organizationId, accountId, false);
        var items = jdbc.sql("""
                SELECT t.*, v.id AS draft_id FROM workflow_templates t
                LEFT JOIN workflow_template_versions v ON v.template_id = t.id AND v.status = 'DRAFT'
                WHERE t.organization_id = :org ORDER BY t.updated_at DESC, t.id LIMIT :size OFFSET :offset
                """).param("org", organizationId).param("size", size).param("offset", (long) page * size)
                .query(WorkflowTemplateService::readTemplate).list();
        long total = jdbc.sql("SELECT count(*) FROM workflow_templates WHERE organization_id = :org")
                .param("org", organizationId).query(Long.class).single();
        return new TemplatePage(items, page, size, total, Math.ceilDiv(total, size));
    }

    @Transactional
    public Template get(UUID organizationId, UUID accountId, UUID templateId) {
        return getWithAccess(organizationId, accountId, templateId, false);
    }

    @Transactional
    public Template update(UUID organizationId, UUID accountId, UUID templateId,
            String name, String description, String category) {
        draftVersionId(organizationId, accountId, templateId, true);
        jdbc.sql("""
                UPDATE workflow_templates SET name = COALESCE(:name, name),
                    description = COALESCE(:description, description), category = COALESCE(:category, category),
                    updated_at = CURRENT_TIMESTAMP WHERE id = :id AND organization_id = :org
                """).param("id", templateId).param("org", organizationId).param("name", name)
                .param("description", description).param("category", category).update();
        return findTemplate(organizationId, templateId);
    }

    @Transactional
    public void delete(UUID organizationId, UUID accountId, UUID templateId) {
        requireAccess(organizationId, accountId, true);
        requireDraft(findTemplate(organizationId, templateId));
        if (jdbc.sql("SELECT EXISTS (SELECT 1 FROM workflow_template_versions WHERE template_id = :id AND status = 'PUBLISHED')")
                .param("id", templateId).query(Boolean.class).single()) {
            throw new TemplateConflict();
        }
        jdbc.sql("DELETE FROM workflow_edges WHERE template_version_id IN (SELECT id FROM workflow_template_versions WHERE template_id = :id)")
                .param("id", templateId).update();
        jdbc.sql("DELETE FROM workflow_nodes WHERE template_version_id IN (SELECT id FROM workflow_template_versions WHERE template_id = :id)")
                .param("id", templateId).update();
        jdbc.sql("DELETE FROM workflow_template_versions WHERE template_id = :id").param("id", templateId).update();
        jdbc.sql("DELETE FROM workflow_templates WHERE id = :id AND organization_id = :org")
                .param("id", templateId).param("org", organizationId).update();
    }

    private void requireAccess(UUID organizationId, UUID accountId, boolean write) {
        if (!access.checkPermission(organizationId, accountId, "workflow:manage", write)) {
            throw new TemplateNotFound();
        }
    }

    UUID draftVersionId(UUID organizationId, UUID accountId, UUID templateId, boolean write) {
        var template = getWithAccess(organizationId, accountId, templateId, write);
        if ("ARCHIVED".equals(template.status()) || template.draftVersionId() == null) {
            throw new TemplateConflict();
        }
        return template.draftVersionId();
    }

    Template getWithAccess(UUID organizationId, UUID accountId, UUID templateId, boolean write) {
        requireAccess(organizationId, accountId, write);
        return findTemplate(organizationId, templateId);
    }

    private Template findTemplate(UUID organizationId, UUID templateId) {
        return jdbc.sql("""
                SELECT t.*, v.id AS draft_id FROM workflow_templates t
                LEFT JOIN workflow_template_versions v ON v.template_id = t.id AND v.status = 'DRAFT'
                WHERE t.id = :id AND t.organization_id = :org
                """).param("id", templateId).param("org", organizationId)
                .query(WorkflowTemplateService::readTemplate).optional().orElseThrow(TemplateNotFound::new);
    }

    private void requireDraft(Template template) {
        if (!"DRAFT".equals(template.status()) || template.draftVersionId() == null) {
            throw new TemplateConflict();
        }
    }

    private static Template readTemplate(ResultSet row, int index) throws SQLException {
        return new Template(row.getObject("id", UUID.class), row.getObject("organization_id", UUID.class),
                row.getString("name"), row.getString("description"), row.getString("category"),
                row.getString("status"), row.getObject("draft_id", UUID.class));
    }

    record Template(UUID id, UUID organizationId, String name, String description, String category,
                    String status, UUID draftVersionId) {
    }

    record TemplatePage(List<Template> items, int page, int size, long totalElements, long totalPages) {
    }

    static class TemplateNotFound extends RuntimeException {
    }

    static class TemplateConflict extends RuntimeException {
    }
}
