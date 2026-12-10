package com.flowpilot.flowpilot_backend.reporting;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

@RestController
@Profile("dev & !prod")
@RequestMapping("/api/organizations/{organizationId}")
class ReportingController {
    private final ReportingService reports;

    ReportingController(ReportingService reports) {
        this.reports = reports;
    }

    @GetMapping("/analytics/overview")
    ReportingService.Overview overview(@PathVariable("organizationId") UUID org, @AuthenticationPrincipal Jwt jwt,
                                       @ModelAttribute Range range) {
        return reports.overview(org, account(jwt), range.window(), range.templateId());
    }

    @GetMapping("/analytics/workflows/{templateId}")
    ReportingService.Overview workflow(@PathVariable("organizationId") UUID org, @AuthenticationPrincipal Jwt jwt,
            @PathVariable("templateId") UUID template, @ModelAttribute Range range) {
        return reports.overview(org, account(jwt), range.window(), template);
    }

    @GetMapping("/analytics/bottlenecks")
    List<ReportingService.Bottleneck> bottlenecks(@PathVariable("organizationId") UUID org,
            @AuthenticationPrincipal Jwt jwt, @ModelAttribute Range range) {
        return reports.bottlenecks(org, account(jwt), range.window(), range.templateId());
    }

    @GetMapping("/analytics/bottlenecks/{nodeId}/tasks")
    ReportingService.Page<ReportingService.SlowTask> samples(@PathVariable("organizationId") UUID org,
            @AuthenticationPrincipal Jwt jwt, @PathVariable("nodeId") UUID node, @ModelAttribute Range range,
            @RequestParam(defaultValue = "0") @Min(0) int page, @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return reports.samples(org, account(jwt), range.window(), range.templateId(), node, page, size);
    }

    @GetMapping("/analytics/assignees")
    ReportingService.Page<ReportingService.Workload> assignees(@PathVariable("organizationId") UUID org,
            @AuthenticationPrincipal Jwt jwt, @ModelAttribute Range range,
            @RequestParam(defaultValue = "0") @Min(0) int page, @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return reports.assignees(org, account(jwt), range.window(), range.templateId(), page, size);
    }

    @GetMapping("/audit")
    ReportingService.Page<ReportingService.AuditEvent> audit(@PathVariable("organizationId") UUID org,
            @AuthenticationPrincipal Jwt jwt, @ModelAttribute Range range,
            @RequestParam(defaultValue = "") @Size(max = 100) String search, @RequestParam(required = false) UUID actorId,
            @RequestParam(required = false) UUID resourceId,
            @RequestParam(defaultValue = "0") @Min(0) int page, @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return reports.audit(org, account(jwt), range.window(), search, actorId, resourceId, page, size);
    }

    private UUID account(Jwt jwt) {
        try {
            return UUID.fromString(jwt.getSubject());
        } catch (IllegalArgumentException | NullPointerException error) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid account identity.");
        }
    }

    record Range(OffsetDateTime from, OffsetDateTime to, UUID templateId) {
        ReportingService.Window window() {
            OffsetDateTime end = to == null ? OffsetDateTime.now(ZoneOffset.UTC) : to;
            OffsetDateTime start = from == null ? end.minusDays(30) : from;
            if (!start.isBefore(end) || start.plusDays(366).isBefore(end)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose a date range of up to 366 days.");
            }
            return new ReportingService.Window(start, to);
        }
    }
}

