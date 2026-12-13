package com.flowpilot.flowpilot_backend.workflow;

import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@EnabledIfSystemProperty(named = "flowpilot.integration-tests", matches = "true")
@Transactional
class WorkflowDefinitionPersistenceTests {
    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private EntityManager entities;

    private final UUID accountId = UUID.randomUUID();
    private final UUID templateId = UUID.randomUUID();

    @BeforeEach
    void createTemplate() {
        UUID organizationId = UUID.randomUUID();
        jdbc.update("INSERT INTO users (id, email, password_hash, full_name) VALUES (?, ?, ?, ?)",
                accountId, accountId + "@example.test", "test-placeholder", "Demo Designer");
        jdbc.update("INSERT INTO organizations (id, name, slug) VALUES (?, ?, ?)",
                organizationId, "Demo Org", "workflow-" + organizationId);
        jdbc.update("INSERT INTO workflow_templates (id, organization_id, name, created_by) VALUES (?, ?, ?, ?)",
                templateId, organizationId, "Purchase approval", accountId);
    }

    @Test
    void loadsTheFourWorkflowEntitiesAndRejectsACrossVersionEdge() {
        UUID publishedVersion = insertDraft(1);
        UUID start = insertNode(publishedVersion, "start", "START");
        UUID end = insertNode(publishedVersion, "end", "END");
        UUID edge = insertEdge(publishedVersion, start, end, "finish");
        jdbc.update("""
                UPDATE workflow_template_versions SET status = 'PUBLISHED', definition_json = '{}'::jsonb,
                    published_by = ?, published_at = CURRENT_TIMESTAMP WHERE id = ?
                """, accountId, publishedVersion);
        UUID nextVersion = insertDraft(2);
        UUID nextStart = insertNode(nextVersion, "start", "START");

        assertThat(entities.find(WorkflowTemplate.class, templateId)).isNotNull();
        assertThat(entities.find(WorkflowTemplateVersion.class, publishedVersion)).isNotNull();
        assertThat(entities.find(WorkflowNode.class, nextStart)).isNotNull();
        assertThat(entities.find(WorkflowEdge.class, edge)).isNotNull();

        assertThatThrownBy(() -> insertEdge(nextVersion, nextStart, end, "cross-version"))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void rejectsAnInstanceWhoseTemplateBelongsToAnotherOrganization() {
        UUID version = insertDraft(1);
        UUID otherOrg = UUID.randomUUID();
        jdbc.update("INSERT INTO organizations (id, name, slug) VALUES (?, ?, ?)",
                otherOrg, "Other Org", "workflow-" + otherOrg);
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO workflow_instances (id, organization_id, template_id, template_version_id, started_by)
                VALUES (?, ?, ?, ?, ?)
                """, UUID.randomUUID(), otherOrg, templateId, version, accountId))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void allowsOnlyOneDraftPerTemplate() {
        insertDraft(1);

        assertThatThrownBy(() -> insertDraft(2)).isInstanceOf(DuplicateKeyException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "UPDATE workflow_template_versions SET definition_json = '{\"changed\":true}'::jsonb WHERE id = ?",
            "DELETE FROM workflow_template_versions WHERE id = ?",
            "UPDATE workflow_nodes SET name = 'changed' WHERE template_version_id = ?",
            "DELETE FROM workflow_nodes WHERE template_version_id = ?",
            "INSERT INTO workflow_nodes (id, template_version_id, node_key, node_type, name) VALUES (gen_random_uuid(), ?, 'extra', 'TASK', 'Extra')",
            "UPDATE workflow_edges SET label = 'changed' WHERE template_version_id = ?",
            "DELETE FROM workflow_edges WHERE template_version_id = ?"
    })
    void postgresRejectsWritesToPublishedGraphs(String statement) {
        UUID version = insertDraft(1);
        UUID start = insertNode(version, "start", "START");
        UUID end = insertNode(version, "end", "END");
        insertEdge(version, start, end, "finish");
        jdbc.update("""
                UPDATE workflow_template_versions SET status = 'PUBLISHED', definition_json = '{}'::jsonb,
                    published_by = ?, published_at = CURRENT_TIMESTAMP WHERE id = ?
                """, accountId, version);

        assertThatThrownBy(() -> jdbc.update(statement, version))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("immutable");
    }

    private UUID insertDraft(int versionNumber) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO workflow_template_versions (id, template_id, version_number) VALUES (?, ?, ?)",
                id, templateId, versionNumber);
        return id;
    }

    private UUID insertNode(UUID version, String key, String type) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO workflow_nodes (id, template_version_id, node_key, node_type, name) VALUES (?, ?, ?, ?, ?)",
                id, version, key, type, key);
        return id;
    }

    private UUID insertEdge(UUID version, UUID source, UUID target, String key) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO workflow_edges (id, template_version_id, edge_key, source_node_id, target_node_id)
                VALUES (?, ?, ?, ?, ?)
                """, id, version, key, source, target);
        return id;
    }
}
