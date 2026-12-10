package com.flowpilot.flowpilot_backend.workflow;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.List;
import java.util.UUID;

interface WorkflowNodeRepository extends JpaRepository<WorkflowNode, UUID> {
    Optional<WorkflowNode> findByTemplateVersionIdAndId(UUID versionId, UUID id);

    Page<WorkflowNode> findByTemplateVersionId(UUID versionId, Pageable pageable);

    List<WorkflowNode> findByTemplateVersionIdOrderByNodeKey(UUID versionId);

    boolean existsByTemplateVersionIdAndNodeKey(UUID versionId, String key);

    boolean existsByTemplateVersionIdAndId(UUID versionId, UUID id);
}
