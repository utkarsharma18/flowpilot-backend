package com.flowpilot.flowpilot_backend.workflow;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.List;
import java.util.UUID;

interface WorkflowEdgeRepository extends JpaRepository<WorkflowEdge, UUID> {
    Optional<WorkflowEdge> findByTemplateVersionIdAndId(UUID versionId, UUID id);

    Page<WorkflowEdge> findByTemplateVersionId(UUID versionId, Pageable pageable);

    List<WorkflowEdge> findByTemplateVersionIdOrderByEdgeKey(UUID versionId);

    boolean existsByTemplateVersionIdAndEdgeKey(UUID versionId, String key);
}
