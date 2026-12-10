package com.flowpilot.flowpilot_backend.workflow;

import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.net.URI;
import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;

@RestController
@Profile("dev & !prod")
@RequestMapping("/api/organizations/{organizationId}/workflow-templates")
@SecurityRequirement(name = "bearerAuth")
class WorkflowTemplateController {
    private final WorkflowTemplateService templates;
    private final WorkflowNodeService nodes;
    private final WorkflowEdgeService edges;
    private final WorkflowValidationService validation;
    private final WorkflowVersionService versions;

    WorkflowTemplateController(WorkflowTemplateService templates, WorkflowNodeService nodes, WorkflowEdgeService edges,
                               WorkflowValidationService validation, WorkflowVersionService versions) {
        this.templates = templates;
        this.nodes = nodes;
        this.edges = edges;
        this.validation = validation;
        this.versions = versions;
    }

    @PostMapping("/{templateId}/validate")
    public WorkflowGraphValidator.Result validate(@PathVariable("organizationId") UUID organizationId,
            @PathVariable("templateId") UUID templateId, @Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt) {
        return validation.validate(organizationId, accountId(jwt), templateId);
    }

    @PostMapping("/{templateId}/publish")
    public WorkflowVersionService.VersionDetail publish(@PathVariable("organizationId") UUID organizationId,
            @PathVariable("templateId") UUID templateId, @Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt) {
        return versions.publish(organizationId, accountId(jwt), templateId);
    }

    @PostMapping("/{templateId}/versions/draft")
    public ResponseEntity<WorkflowVersionService.VersionDetail> createDraft(@PathVariable("organizationId") UUID organizationId,
            @PathVariable("templateId") UUID templateId, @Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt) {
        var draft = versions.createDraft(organizationId, accountId(jwt), templateId);
        return ResponseEntity.created(URI.create("/api/organizations/" + organizationId + "/workflow-templates/"
                + templateId + "/versions/" + draft.version().id())).body(draft);
    }

    @GetMapping("/{templateId}/versions")
    public WorkflowVersionService.VersionPage listVersions(@PathVariable("organizationId") UUID organizationId,
            @PathVariable("templateId") UUID templateId, @Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt,
            @RequestParam(name = "page", defaultValue = "0") @Min(0) int page,
            @RequestParam(name = "size", defaultValue = "20") @Min(1) @Max(100) int size) {
        return versions.list(organizationId, accountId(jwt), templateId, page, size);
    }

    @GetMapping("/{templateId}/versions/{versionId}")
    public WorkflowVersionService.VersionDetail getVersion(@PathVariable("organizationId") UUID organizationId,
            @PathVariable("templateId") UUID templateId, @PathVariable("versionId") UUID versionId,
            @Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt) {
        return versions.get(organizationId, accountId(jwt), templateId, versionId);
    }

    @ExceptionHandler(WorkflowVersionService.InvalidDraft.class)
    ProblemDetail invalidDraft(WorkflowVersionService.InvalidDraft exception) {
        var problem = ProblemDetail.forStatusAndDetail(HttpStatus.UNPROCESSABLE_CONTENT, "The workflow draft could not be published.");
        problem.setProperty("issues", exception.issues());
        return problem;
    }

    @PostMapping
    public ResponseEntity<WorkflowTemplateService.Template> create(@PathVariable("organizationId") UUID organizationId,
            @Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt, @Valid @RequestBody CreateTemplate request) {
        var created = templates.create(organizationId, accountId(jwt), request.name(), request.description(), request.category());
        return ResponseEntity.created(URI.create("/api/organizations/" + organizationId + "/workflow-templates/" + created.id()))
                .body(created);
    }

    @GetMapping
    public WorkflowTemplateService.TemplatePage list(@PathVariable("organizationId") UUID organizationId,
            @Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt,
            @RequestParam(name = "page", defaultValue = "0") @Min(0) int page,
            @RequestParam(name = "size", defaultValue = "20") @Min(1) @Max(100) int size) {
        return templates.list(organizationId, accountId(jwt), page, size);
    }

    @GetMapping("/{templateId}")
    public WorkflowTemplateService.Template get(@PathVariable("organizationId") UUID organizationId,
            @PathVariable("templateId") UUID templateId, @Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt) {
        return templates.get(organizationId, accountId(jwt), templateId);
    }

    @PatchMapping("/{templateId}")
    public WorkflowTemplateService.Template update(@PathVariable("organizationId") UUID organizationId,
            @PathVariable("templateId") UUID templateId, @Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody UpdateTemplate request) {
        return templates.update(organizationId, accountId(jwt), templateId, request.name(), request.description(), request.category());
    }

    @DeleteMapping("/{templateId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable("organizationId") UUID organizationId, @PathVariable("templateId") UUID templateId,
            @Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt) {
        templates.delete(organizationId, accountId(jwt), templateId);
    }

    @PostMapping("/{templateId}/nodes")
    public ResponseEntity<WorkflowNodeService.Node> createNode(@PathVariable("organizationId") UUID organizationId,
            @PathVariable("templateId") UUID templateId, @Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody CreateNode request) {
        var fields = new WorkflowNodeService.NodeFields(request.nodeType(), request.name().strip(), request.config(),
                request.positionX(), request.positionY());
        var node = nodes.create(organizationId, accountId(jwt), templateId, request.nodeKey(), fields);
        return ResponseEntity.created(URI.create("/api/organizations/" + organizationId + "/workflow-templates/"
                + templateId + "/nodes/" + node.id())).body(node);
    }

    @GetMapping("/{templateId}/nodes")
    public WorkflowNodeService.NodePage listNodes(@PathVariable("organizationId") UUID organizationId,
            @PathVariable("templateId") UUID templateId, @Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt,
            @RequestParam(name = "page", defaultValue = "0") @Min(0) int page,
            @RequestParam(name = "size", defaultValue = "20") @Min(1) @Max(100) int size) {
        return nodes.list(organizationId, accountId(jwt), templateId, page, size);
    }

    @GetMapping("/{templateId}/nodes/{nodeId}")
    public WorkflowNodeService.Node getNode(@PathVariable("organizationId") UUID organizationId,
            @PathVariable("templateId") UUID templateId, @PathVariable("nodeId") UUID nodeId,
            @Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt) {
        return nodes.get(organizationId, accountId(jwt), templateId, nodeId);
    }

    @PatchMapping("/{templateId}/nodes/{nodeId}")
    public WorkflowNodeService.Node updateNode(@PathVariable("organizationId") UUID organizationId,
            @PathVariable("templateId") UUID templateId, @PathVariable("nodeId") UUID nodeId,
            @Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt, @Valid @RequestBody UpdateNode request) {
        var fields = new WorkflowNodeService.NodeFields(request.nodeType(), request.name(), request.config(),
                request.positionX(), request.positionY());
        return nodes.update(organizationId, accountId(jwt), templateId, nodeId, fields);
    }

    @DeleteMapping("/{templateId}/nodes/{nodeId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteNode(@PathVariable("organizationId") UUID organizationId,
            @PathVariable("templateId") UUID templateId, @PathVariable("nodeId") UUID nodeId,
            @Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt) {
        nodes.delete(organizationId, accountId(jwt), templateId, nodeId);
    }

    @ExceptionHandler(WorkflowNodeService.NodeConflict.class)
    ProblemDetail nodeConflict(WorkflowNodeService.NodeConflict exception) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, exception.getMessage());
    }

    @ExceptionHandler(NodeConfiguration.InvalidConfiguration.class)
    ProblemDetail invalidNodeConfiguration(NodeConfiguration.InvalidConfiguration exception) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, exception.getMessage());
    }

    @PostMapping("/{templateId}/edges")
    public ResponseEntity<WorkflowEdgeService.Edge> createEdge(@PathVariable("organizationId") UUID organizationId,
            @PathVariable("templateId") UUID templateId, @Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody CreateEdge request) {
        var fields = new WorkflowEdgeService.EdgeFields(request.sourceNodeId(), request.targetNodeId(),
                request.label(), request.condition());
        var edge = edges.create(organizationId, accountId(jwt), templateId, request.edgeKey(), fields);
        return ResponseEntity.created(URI.create("/api/organizations/" + organizationId + "/workflow-templates/"
                + templateId + "/edges/" + edge.id())).body(edge);
    }

    @GetMapping("/{templateId}/edges")
    public WorkflowEdgeService.EdgePage listEdges(@PathVariable("organizationId") UUID organizationId,
            @PathVariable("templateId") UUID templateId, @Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt,
            @RequestParam(name = "page", defaultValue = "0") @Min(0) int page,
            @RequestParam(name = "size", defaultValue = "20") @Min(1) @Max(100) int size) {
        return edges.list(organizationId, accountId(jwt), templateId, page, size);
    }

    @GetMapping("/{templateId}/edges/{edgeId}")
    public WorkflowEdgeService.Edge getEdge(@PathVariable("organizationId") UUID organizationId,
            @PathVariable("templateId") UUID templateId, @PathVariable("edgeId") UUID edgeId,
            @Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt) {
        return edges.get(organizationId, accountId(jwt), templateId, edgeId);
    }

    @PutMapping("/{templateId}/edges/{edgeId}")
    public WorkflowEdgeService.Edge replaceEdge(@PathVariable("organizationId") UUID organizationId,
            @PathVariable("templateId") UUID templateId, @PathVariable("edgeId") UUID edgeId,
            @Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt, @Valid @RequestBody ReplaceEdge request) {
        var fields = new WorkflowEdgeService.EdgeFields(request.sourceNodeId(), request.targetNodeId(),
                request.label(), request.condition());
        return edges.replace(organizationId, accountId(jwt), templateId, edgeId, fields);
    }

    @DeleteMapping("/{templateId}/edges/{edgeId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteEdge(@PathVariable("organizationId") UUID organizationId,
            @PathVariable("templateId") UUID templateId, @PathVariable("edgeId") UUID edgeId,
            @Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt) {
        edges.delete(organizationId, accountId(jwt), templateId, edgeId);
    }

    @ExceptionHandler(WorkflowEdgeService.DuplicateEdgeKey.class)
    ProblemDetail duplicateEdgeKey() {
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, "The draft already has an edge with this key.");
    }

    @ExceptionHandler(WorkflowTemplateService.TemplateNotFound.class)
    ProblemDetail notFound() {
        return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, "The requested resource could not be found.");
    }

    @ExceptionHandler(WorkflowTemplateService.TemplateConflict.class)
    ProblemDetail conflict() {
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, "The operation is incompatible with the template's current state.");
    }

    private UUID accountId(Jwt jwt) {
        try {
            return UUID.fromString(jwt.getSubject());
        } catch (IllegalArgumentException | NullPointerException exception) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid account identity.");
        }
    }

    record CreateTemplate(@NotBlank @Size(max = 180) String name, @Size(max = 2000) String description,
                          @Size(max = 80) String category) {
        CreateTemplate {
            name = name == null ? null : name.strip();
        }
    }

    record UpdateTemplate(@Size(min = 1, max = 180) String name, @Size(max = 2000) String description,
                          @Size(max = 80) String category) {
        UpdateTemplate {
            name = name == null ? null : name.strip();
        }
    }

    record CreateNode(@NotBlank @Size(max = 100) @Pattern(regexp = "[A-Za-z0-9_-]+") String nodeKey,
                      @NotNull WorkflowNode.NodeType nodeType, @NotBlank @Size(max = 180) String name,
                      Map<String, Object> config, BigDecimal positionX, BigDecimal positionY) {
    }

    record UpdateNode(WorkflowNode.NodeType nodeType, @Size(min = 1, max = 180) String name,
                      Map<String, Object> config, BigDecimal positionX, BigDecimal positionY) {
        UpdateNode {
            name = name == null ? null : name.strip();
        }
    }

    record CreateEdge(@NotBlank @Size(max = 100) @Pattern(regexp = "[A-Za-z0-9_-]+") String edgeKey,
                      @NotNull UUID sourceNodeId, @NotNull UUID targetNodeId, @Size(max = 120) String label,
                      Map<String, Object> condition) {
    }

    record ReplaceEdge(@NotNull UUID sourceNodeId, @NotNull UUID targetNodeId, @Size(max = 120) String label,
                       Map<String, Object> condition) {
    }
}
