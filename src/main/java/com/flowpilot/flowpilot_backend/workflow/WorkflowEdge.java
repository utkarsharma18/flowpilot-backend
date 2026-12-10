package com.flowpilot.flowpilot_backend.workflow;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.util.Map;
import java.util.UUID;

@Entity
@Table(name = "workflow_edges")
class WorkflowEdge {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(nullable = false)
    private UUID templateVersionId;

    @Column(nullable = false, length = 100)
    private String edgeKey;

    @Column(nullable = false)
    private UUID sourceNodeId;

    @Column(nullable = false)
    private UUID targetNodeId;

    @Column(length = 120)
    private String label;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    private Map<String, Object> conditionJson;

    protected WorkflowEdge() {
    }

    WorkflowEdge(UUID versionId, String key, UUID source, UUID target, String label, Map<String, Object> condition) {
        this.templateVersionId = versionId;
        this.edgeKey = key;
        replace(source, target, label, condition);
    }

    void replace(UUID source, UUID target, String label, Map<String, Object> condition) {
        this.sourceNodeId = source;
        this.targetNodeId = target;
        this.label = label;
        this.conditionJson = condition;
    }

    UUID id() { return id; }
    UUID versionId() { return templateVersionId; }
    String key() { return edgeKey; }
    UUID source() { return sourceNodeId; }
    UUID target() { return targetNodeId; }
    String label() { return label; }
    Map<String, Object> condition() { return conditionJson; }
}
