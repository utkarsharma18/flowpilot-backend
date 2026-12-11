package com.flowpilot.flowpilot_backend.execution;

import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.net.URI;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;
import java.util.UUID;

@RestController
@Profile("dev & !prod")
@RequestMapping("/api/organizations/{organizationId}")
@SecurityRequirement(name = "bearerAuth")
class WorkflowExecutionController {
    private final WorkflowExecutionService execution;
    private final ExecutionCommands commands;
    private final NotificationService notifications;
    private final TaskCollaboration collaboration;

    WorkflowExecutionController(WorkflowExecutionService execution, ExecutionCommands commands, NotificationService notifications, TaskCollaboration collaboration) {
        this.execution = execution;
        this.commands = commands;
        this.notifications = notifications;
        this.collaboration = collaboration;
    }

    @GetMapping("/notifications")
    public NotificationService.Inbox notifications(@PathVariable("organizationId") UUID organizationId,
            @Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt,
            @RequestParam(name = "unread", defaultValue = "false") boolean unread,
            @RequestParam(name = "page", defaultValue = "0") @Min(0) int page,
            @RequestParam(name = "size", defaultValue = "20") @Min(1) @Max(100) int size) {
        return notifications.list(organizationId, accountId(jwt), unread, page, size);
    }

    @PutMapping("/notifications/{notificationId}/read")
    public ResponseEntity<Void> updateNotification(@PathVariable("organizationId") UUID organizationId,
            @PathVariable("notificationId") long notificationId, @Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody NotificationState state) {
        notifications.setRead(organizationId, accountId(jwt), notificationId, state.read());
        return ResponseEntity.noContent().build();
    }

    record NotificationState(@NotNull Boolean read) {
    }

    @GetMapping("/sla/tasks")
    public WorkflowExecutionService.Page<WorkflowExecutionService.Deadline> deadlines(
            @PathVariable("organizationId") UUID organizationId, @Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt,
            @RequestParam(name = "filter", defaultValue = "OPEN") WorkflowExecutionService.DeadlineFilter filter,
            @RequestParam(name = "page", defaultValue = "0") @Min(0) int page,
            @RequestParam(name = "size", defaultValue = "20") @Min(1) @Max(100) int size) {
        return execution.deadlines(organizationId, accountId(jwt), filter, page, size);
    }

    @GetMapping("/workflow-launch-options")
    public List<WorkflowExecutionService.LaunchOption> launchOptions(@PathVariable("organizationId") UUID organizationId,
            @Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt) {
        return execution.launchOptions(organizationId, accountId(jwt));
    }

    @GetMapping("/workflow-instances/{instanceId}/definition")
    public JsonNode definition(@PathVariable("organizationId") UUID organizationId,
            @PathVariable("instanceId") UUID instanceId, @Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt) {
        return execution.definition(organizationId, accountId(jwt), instanceId);
    }

    @PostMapping("/workflow-instances")
    public ResponseEntity<WorkflowExecutionService.Instance> launch(@PathVariable("organizationId") UUID organizationId,
            @Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt, @Valid @RequestBody Launch request,
            @RequestHeader(name = "Idempotency-Key", required = false) @Pattern(regexp = "[!-~]{1,128}") String key) {
        UUID actor = accountId(jwt);
        var instance = commands.run(organizationId, actor, key, "launch", request, WorkflowExecutionService.Instance.class,
                () -> execution.launch(organizationId, actor, request.templateId(), request.versionId(), request.input()));
        return ResponseEntity.created(URI.create("/api/organizations/" + organizationId + "/workflow-instances/" + instance.id()))
                .body(instance);
    }

    @GetMapping("/workflow-instances")
    public WorkflowExecutionService.Page<WorkflowExecutionService.Instance> listInstances(
            @PathVariable("organizationId") UUID organizationId, @Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt,
            @RequestParam(name = "page", defaultValue = "0") @Min(0) int page,
            @RequestParam(name = "size", defaultValue = "20") @Min(1) @Max(100) int size) {
        return execution.listInstances(organizationId, accountId(jwt), page, size);
    }

    @GetMapping("/workflow-instances/{instanceId}")
    public WorkflowExecutionService.Instance getInstance(@PathVariable("organizationId") UUID organizationId,
            @PathVariable("instanceId") UUID instanceId, @Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt) {
        return execution.getInstance(organizationId, accountId(jwt), instanceId);
    }

    @GetMapping("/workflow-instances/{instanceId}/history")
    public WorkflowExecutionService.Page<ExecutionEvents.Event> history(
            @PathVariable("organizationId") UUID organizationId, @PathVariable("instanceId") UUID instanceId,
            @Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt,
            @RequestParam(name = "page", defaultValue = "0") @Min(0) int page,
            @RequestParam(name = "size", defaultValue = "20") @Min(1) @Max(100) int size) {
        return execution.history(organizationId, accountId(jwt), instanceId, page, size);
    }

    @PostMapping("/workflow-instances/{instanceId}/cancel")
    public WorkflowExecutionService.Instance cancel(@PathVariable("organizationId") UUID organizationId,
            @PathVariable("instanceId") UUID instanceId, @Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt,
            @RequestHeader(name = "Idempotency-Key", required = false) @Pattern(regexp = "[!-~]{1,128}") String key) {
        UUID actor = accountId(jwt);
        return commands.run(organizationId, actor, key, "cancel:" + instanceId, null,
                WorkflowExecutionService.Instance.class, () -> execution.cancel(organizationId, actor, instanceId),
                () -> execution.requireCancellationAccess(organizationId, actor, instanceId));
    }

    @GetMapping("/tasks/my")
    public WorkflowExecutionService.Page<WorkflowExecutionService.Task> listTasks(
            @PathVariable("organizationId") UUID organizationId, @Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt,
            @RequestParam(name = "page", defaultValue = "0") @Min(0) int page,
            @RequestParam(name = "size", defaultValue = "20") @Min(1) @Max(100) int size) {
        return execution.listTasks(organizationId, accountId(jwt), page, size);
    }

    @GetMapping("/tasks/{taskId}")
    public WorkflowExecutionService.Task getTask(@PathVariable("organizationId") UUID organizationId,
            @PathVariable("taskId") UUID taskId, @Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt) {
        return execution.getTask(organizationId, accountId(jwt), taskId);
    }

    @PostMapping("/tasks/{taskId}/claim")
    public WorkflowExecutionService.Task claimTask(@PathVariable("organizationId") UUID organizationId,
            @PathVariable("taskId") UUID taskId, @Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt,
            @RequestHeader(name = "Idempotency-Key", required = false) @Pattern(regexp = "[!-~]{1,128}") String key) {
        UUID actor = accountId(jwt);
        return commands.run(organizationId, actor, key, "claim:" + taskId, null,
                WorkflowExecutionService.Task.class, () -> execution.claimTask(organizationId, actor, taskId),
                () -> execution.requireTaskReplayAccess(organizationId, actor, taskId));
    }

    @PostMapping("/tasks/{taskId}/start")
    public WorkflowExecutionService.Task startTask(@PathVariable("organizationId") UUID organizationId,
            @PathVariable("taskId") UUID taskId, @Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt,
            @RequestHeader(name = "Idempotency-Key", required = false) @Pattern(regexp = "[!-~]{1,128}") String key) {
        UUID actor = accountId(jwt);
        return commands.run(organizationId, actor, key, "start:" + taskId, null,
                WorkflowExecutionService.Task.class, () -> execution.startTask(organizationId, actor, taskId),
                () -> execution.requireTaskReplayAccess(organizationId, actor, taskId));
    }

    @PostMapping("/tasks/{taskId}/complete")
    public WorkflowExecutionService.Task completeTask(@PathVariable("organizationId") UUID organizationId,
            @PathVariable("taskId") UUID taskId, @Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt,
            @RequestBody(required = false) Completion request,
            @RequestHeader(name = "Idempotency-Key", required = false) @Pattern(regexp = "[!-~]{1,128}") String key) {
        UUID actor = accountId(jwt);
        Map<String, Object> output = request == null || request.output() == null ? Map.of() : request.output();
        return commands.run(organizationId, actor, key, "complete:" + taskId, new Completion(output),
                WorkflowExecutionService.Task.class, () -> execution.completeTask(organizationId, actor, taskId, output),
                () -> execution.requireTaskReplayAccess(organizationId, actor, taskId));
    }

    @PostMapping("/tasks/{taskId}/approve")
    public WorkflowExecutionService.Task approve(@PathVariable("organizationId") UUID organizationId,
            @PathVariable("taskId") UUID taskId, @Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody(required = false) Decision request,
            @RequestHeader(name = "Idempotency-Key", required = false) @Pattern(regexp = "[!-~]{1,128}") String key) {
        UUID actor = accountId(jwt);
        String comment = request == null || request.comment() == null ? null : request.comment().strip();
        return commands.run(organizationId, actor, key, "approve:" + taskId, new Decision(comment),
                WorkflowExecutionService.Task.class, () -> execution.decideTask(organizationId, actor, taskId,
                        WorkflowExecutionService.ApprovalOutcome.APPROVED, comment),
                () -> execution.requireTaskReplayAccess(organizationId, actor, taskId));
    }

    @PostMapping("/tasks/{taskId}/reject")
    public WorkflowExecutionService.Task reject(@PathVariable("organizationId") UUID organizationId,
            @PathVariable("taskId") UUID taskId, @Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody(required = false) Decision request,
            @RequestHeader(name = "Idempotency-Key", required = false) @Pattern(regexp = "[!-~]{1,128}") String key) {
        UUID actor = accountId(jwt);
        String comment = request == null || request.comment() == null ? null : request.comment().strip();
        return commands.run(organizationId, actor, key, "reject:" + taskId, new Decision(comment),
                WorkflowExecutionService.Task.class, () -> execution.decideTask(organizationId, actor, taskId,
                        WorkflowExecutionService.ApprovalOutcome.REJECTED, comment),
                () -> execution.requireTaskReplayAccess(organizationId, actor, taskId));
    }

    @GetMapping("/tasks/{taskId}/comments")
    public WorkflowExecutionService.Page<TaskCollaboration.Comment> comments(
            @PathVariable("organizationId") UUID org, @PathVariable("taskId") UUID task,
            @Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt,
            @RequestParam(defaultValue = "0") @Min(0) int page, @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return collaboration.comments(org, accountId(jwt), task, page, size);
    }

    @PostMapping("/tasks/{taskId}/comments")
    public ResponseEntity<Void> comment(@PathVariable("organizationId") UUID org, @PathVariable("taskId") UUID task,
            @Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt, @Valid @RequestBody CommentInput input) {
        collaboration.comment(org, accountId(jwt), task, input.body());
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/tasks/{taskId}/attachments")
    public WorkflowExecutionService.Page<TaskCollaboration.Attachment> attachments(
            @PathVariable("organizationId") UUID org, @PathVariable("taskId") UUID task,
            @Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt,
            @RequestParam(defaultValue = "0") @Min(0) int page, @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return collaboration.attachments(org, accountId(jwt), task, page, size);
    }

    @PostMapping(path = "/tasks/{taskId}/attachments", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<Void> upload(@PathVariable("organizationId") UUID org, @PathVariable("taskId") UUID task,
            @Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt, @RequestParam("file") MultipartFile file) throws IOException {
        collaboration.upload(org, accountId(jwt), task, file);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/tasks/{taskId}/attachments/{attachmentId}")
    public ResponseEntity<byte[]> download(@PathVariable("organizationId") UUID org, @PathVariable("taskId") UUID task,
            @PathVariable("attachmentId") UUID attachment, @Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt) {
        var file = collaboration.download(org, accountId(jwt), task, attachment);
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_OCTET_STREAM).cacheControl(CacheControl.noStore())
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(file.filename(), StandardCharsets.UTF_8).build().toString())
                .body(file.content());
    }

    @GetMapping("/tasks/{taskId}/assignment-history")
    public WorkflowExecutionService.Page<TaskCollaboration.Assignment> assignments(
            @PathVariable("organizationId") UUID org, @PathVariable("taskId") UUID task,
            @Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt,
            @RequestParam(defaultValue = "0") @Min(0) int page, @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return collaboration.assignments(org, accountId(jwt), task, page, size);
    }

    @PutMapping("/tasks/{taskId}/assignment")
    public WorkflowExecutionService.Task reassign(@PathVariable("organizationId") UUID org, @PathVariable("taskId") UUID task,
            @Parameter(hidden = true) @AuthenticationPrincipal Jwt jwt, @RequestBody AssignmentInput input) {
        return execution.reassign(org, accountId(jwt), task, input.userId(), input.teamId());
    }

    record CommentInput(@NotBlank @Size(max = 4000) String body) {}
    record AssignmentInput(UUID userId, UUID teamId) {}

    @ExceptionHandler(WorkflowExecutionService.InvalidDecision.class)
    ProblemDetail invalidDecision(WorkflowExecutionService.InvalidDecision exception) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, exception.getMessage());
    }

    @ExceptionHandler(WorkflowExecutionService.NotFound.class)
    ProblemDetail notFound() {
        return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, "The requested resource could not be found.");
    }

    @ExceptionHandler(WorkflowExecutionService.Conflict.class)
    ProblemDetail conflict(WorkflowExecutionService.Conflict exception) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, exception.getMessage());
    }

    private UUID accountId(Jwt jwt) {
        try {
            return UUID.fromString(jwt.getSubject());
        } catch (IllegalArgumentException | NullPointerException exception) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid account identity.");
        }
    }

    record Launch(@NotNull UUID templateId, UUID versionId, Map<String, Object> input) {
    }

    record Completion(Map<String, Object> output) {
    }

    record Decision(@Size(max = 2000) String comment) {
    }
}
