package com.flowpilot.flowpilot_backend.execution;

import com.flowpilot.flowpilot_backend.reporting.AuditLog;
import com.flowpilot.flowpilot_backend.web.RequiresCurrentAccount;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;

@Service
@RequiresCurrentAccount
class TaskCollaboration {
    private static final int MAX_BYTES = 5 * 1024 * 1024;
    private static final String SCOPE = " WHERE organization_id = :org AND task_id = :task";
    private final JdbcClient jdbc;
    private final WorkflowExecutionService execution;
    private final AuditLog audit;
    private final Optional<AttachmentScanner> scanner;

    TaskCollaboration(JdbcClient jdbc, WorkflowExecutionService execution, AuditLog audit,
                      Optional<AttachmentScanner> scanner) {
        this.jdbc = jdbc;
        this.execution = execution;
        this.audit = audit;
        this.scanner = scanner;
    }

    @Transactional
    public WorkflowExecutionService.Page<Comment> comments(UUID org, UUID accountId, UUID task, int page, int size) {
        execution.getTask(org, accountId, task);
        var items = scoped("SELECT id, author_id, body, created_at FROM task_comments" + SCOPE
                + " ORDER BY id DESC LIMIT :size OFFSET :offset", org, task)
                .param("size", size).param("offset", (long) page * size)
                .query((row, index) -> new Comment(row.getLong("id"), row.getObject("author_id", UUID.class),
                        row.getString("body"), row.getObject("created_at", OffsetDateTime.class))).list();
        long total = count("task_comments", org, task);
        return new WorkflowExecutionService.Page<>(items, page, size, total, Math.ceilDiv(total, size));
    }

    @Transactional
    public void comment(UUID org, UUID accountId, UUID task, String body) {
        execution.getTask(org, accountId, task);
        scoped("""
                INSERT INTO task_comments (organization_id, task_id, author_id, body)
                VALUES (:org, :task, :actor, :body)
                """, org, task).param("actor", accountId).param("body", body.strip()).update();
        audit.append(org, accountId, "TASK_COMMENT_ADDED", "TASK", task);
    }

    @Transactional
    public WorkflowExecutionService.Page<Attachment> attachments(UUID org, UUID accountId, UUID task, int page, int size) {
        execution.getTask(org, accountId, task);
        var items = scoped("SELECT id, filename, size_bytes, content_type, created_at FROM task_attachments" + SCOPE
                + " ORDER BY created_at DESC, id LIMIT :size OFFSET :offset", org, task)
                .param("size", size).param("offset", (long) page * size)
                .query((row, index) -> new Attachment(row.getObject("id", UUID.class), row.getString("filename"),
                        row.getInt("size_bytes"), row.getString("content_type"),
                        row.getObject("created_at", OffsetDateTime.class))).list();
        long total = count("task_attachments", org, task);
        return new WorkflowExecutionService.Page<>(items, page, size, total, Math.ceilDiv(total, size));
    }

    @Transactional
    public void upload(UUID org, UUID accountId, UUID task, MultipartFile file) throws IOException {
        execution.getTask(org, accountId, task);
        if (file.isEmpty() || file.getSize() > MAX_BYTES) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose a file between 1 byte and 5 MiB.");
        }
        String name = file.getOriginalFilename();
        if (name == null || !name.matches("[\\p{L}\\p{N}][\\p{L}\\p{N} ._()-]{0,254}") || name.endsWith(".")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Use a filename with letters, numbers, spaces, dots, underscores, hyphens or parentheses.");
        }
        byte[] bytes;
        try (var stream = file.getInputStream()) {
            bytes = stream.readNBytes(MAX_BYTES + 1);
        }
        if (bytes.length == 0 || bytes.length > MAX_BYTES) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose a file between 1 byte and 5 MiB.");
        }
        String type = allowedType(name, bytes);
        if (scanner.isPresent()) {
            scan(scanner.orElseThrow(), bytes);
        }
        scoped("""
                INSERT INTO task_attachments (id, organization_id, task_id, uploader_id, filename, content_type, content)
                VALUES (:id, :org, :task, :actor, :name, :type, :content)
                """, org, task).param("id", UUID.randomUUID()).param("actor", accountId)
                .param("name", name).param("type", type).param("content", bytes).update();
        audit.append(org, accountId, "TASK_ATTACHMENT_UPLOADED", "TASK", task);
    }

    @Transactional
    public Download download(UUID org, UUID accountId, UUID task, UUID id) {
        execution.getTask(org, accountId, task);
        return scoped("SELECT filename, content FROM task_attachments" + SCOPE + " AND id = :id", org, task)
                .param("id", id).query((row, index) -> new Download(row.getString("filename"), row.getBytes("content")))
                .optional().orElseThrow(WorkflowExecutionService.NotFound::new);
    }

    @Transactional
    public WorkflowExecutionService.Page<Assignment> assignments(UUID org, UUID accountId, UUID task, int page, int size) {
        execution.getTask(org, accountId, task);
        var items = scoped("""
                SELECT id, actor_id, kind, previous_user_id, previous_team_id, user_id, team_id, created_at
                FROM task_assignment_history
                """ + SCOPE + " ORDER BY id DESC LIMIT :size OFFSET :offset", org, task)
                .param("size", size).param("offset", (long) page * size)
                .query((row, index) -> new Assignment(row.getLong("id"), row.getObject("actor_id", UUID.class),
                        row.getString("kind"), row.getObject("previous_user_id", UUID.class),
                        row.getObject("previous_team_id", UUID.class), row.getObject("user_id", UUID.class),
                        row.getObject("team_id", UUID.class), row.getObject("created_at", OffsetDateTime.class))).list();
        long total = count("task_assignment_history", org, task);
        return new WorkflowExecutionService.Page<>(items, page, size, total, Math.ceilDiv(total, size));
    }

    private long count(String table, UUID org, UUID task) {
        return scoped("SELECT count(*) FROM " + table + SCOPE, org, task).query(Long.class).single();
    }

    private JdbcClient.StatementSpec scoped(String sql, UUID org, UUID task) {
        return jdbc.sql(sql).param("org", org).param("task", task);
    }

    private void scan(AttachmentScanner adapter, byte[] bytes) {
        boolean clean;
        try {
            clean = adapter.isClean(ByteBuffer.wrap(bytes).asReadOnlyBuffer());
        } catch (IOException failure) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Attachment scanning is temporarily unavailable.");
        }
        if (!clean) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, "The attachment did not pass the safety scan.");
        }
    }

    private String allowedType(String filename, byte[] bytes) {
        String name = filename.toLowerCase(java.util.Locale.ROOT);
        if (name.endsWith(".png") && startsWith(bytes, "89504e470d0a1a0a")) return "image/png";
        if ((name.endsWith(".jpg") || name.endsWith(".jpeg")) && startsWith(bytes, "ffd8ff")) return "image/jpeg";
        if (name.endsWith(".pdf") && startsWith(bytes, "255044462d")) return "application/pdf";
        if (name.endsWith(".txt") && isText(bytes)) return "text/plain";
        throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "Upload a PDF, PNG, JPEG or UTF-8 text file.");
    }

    private boolean startsWith(byte[] bytes, String hex) {
        byte[] prefix = HexFormat.of().parseHex(hex);
        return bytes.length > prefix.length && Arrays.equals(bytes, 0, prefix.length, prefix, 0, prefix.length);
    }

    private boolean isText(byte[] bytes) {
        try {
            return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).chars()
                    .noneMatch(value -> Character.isISOControl(value) && value != '\n' && value != '\r' && value != '\t');
        } catch (CharacterCodingException invalid) {
            return false;
        }
    }

    record Comment(long id, UUID authorId, String body, OffsetDateTime createdAt) {}
    record Attachment(UUID id, String filename, int sizeBytes, String contentType, OffsetDateTime createdAt) {}
    record Download(String filename, byte[] content) {}
    record Assignment(long id, UUID actorId, String kind, UUID previousUserId, UUID previousTeamId,
                      UUID userId, UUID teamId, OffsetDateTime createdAt) {}
}

