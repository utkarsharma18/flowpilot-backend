package com.flowpilot.flowpilot_backend.workflow;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;

@Entity
@Table(name = "workflow_nodes")
class WorkflowNode {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(nullable = false)
    private UUID templateVersionId;

    @Column(nullable = false, length = 100)
    private String nodeKey;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private NodeType nodeType;

    @Column(nullable = false, length = 180)
    private String name;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb")
    private Map<String, Object> configJson;

    @Column(name = "position_x")
    private BigDecimal positionX;

    @Column(name = "position_y")
    private BigDecimal positionY;

    protected WorkflowNode() {
    }

    WorkflowNode(UUID versionId, String key, NodeType type, String name, Map<String, Object> config,
                 BigDecimal x, BigDecimal y) {
        this.templateVersionId = versionId;
        this.nodeKey = key;
        this.nodeType = type;
        this.name = name;
        this.configJson = config == null ? Map.of() : config;
        this.positionX = x;
        this.positionY = y;
    }

    void update(NodeType type, String name, Map<String, Object> config, BigDecimal x, BigDecimal y) {
        if (type != null) { this.nodeType = type; }
        if (name != null) { this.name = name; }
        if (config != null) { this.configJson = config; }
        if (x != null) { this.positionX = x; }
        if (y != null) { this.positionY = y; }
    }

    UUID id() { return id; }
    UUID versionId() { return templateVersionId; }
    String key() { return nodeKey; }
    NodeType type() { return nodeType; }
    String name() { return name; }
    Map<String, Object> config() { return configJson; }
    BigDecimal x() { return positionX; }
    BigDecimal y() { return positionY; }

    enum NodeType { START, END, TASK, APPROVAL, DECISION, PARALLEL_SPLIT, PARALLEL_JOIN }
}
