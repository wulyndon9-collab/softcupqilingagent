package com.cup.opsagent.api;

import com.cup.opsagent.audit.AuditIntegrityResult;
import com.cup.opsagent.audit.AuditIntegrityService;
import com.cup.opsagent.audit.AuditLogService;
import com.cup.opsagent.audit.AuditTrace;
import com.cup.opsagent.audit.TraceRetrospective;
import com.cup.opsagent.audit.TraceRetrospectiveService;
import com.cup.opsagent.auth.Actor;
import com.cup.opsagent.auth.CurrentActor;
import com.cup.opsagent.auth.Permission;
import org.springframework.http.ResponseEntity;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/audit")
public class AuditController {

    private final AuditLogService auditLogService;
    private final AuditIntegrityService auditIntegrityService;
    private final TraceRetrospectiveService retrospectiveService;

    @Autowired
    public AuditController(AuditLogService auditLogService, AuditIntegrityService auditIntegrityService, TraceRetrospectiveService retrospectiveService) {
        this.auditLogService = auditLogService;
        this.auditIntegrityService = auditIntegrityService;
        this.retrospectiveService = retrospectiveService;
    }

    @GetMapping("/traces")
    public PageResponse<AuditTrace> listTraces(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size,
            @CurrentActor Actor actor
    ) {
        require(actor, Permission.VIEW_AUDIT);
        PageParameters pagination = new PageParameters(page, size);
        List<AuditTrace> items = List.copyOf(auditLogService.listTraces(
                pagination.offset(), pagination.size()));
        return PageResponse.of(items, pagination, auditLogService.countTraces());
    }

    /** Compatibility constructor for focused controller tests and local callers. */
    public AuditController(AuditLogService auditLogService, AuditIntegrityService auditIntegrityService) {
        this(auditLogService, auditIntegrityService, new TraceRetrospectiveService());
    }

    @GetMapping("/traces/{traceId}/integrity")
    public AuditIntegrityResult checkTraceIntegrity(@PathVariable String traceId, @CurrentActor Actor actor) {
        require(actor, Permission.VERIFY_AUDIT_INTEGRITY);
        return auditIntegrityService.check(traceId);
    }

    @GetMapping("/traces/{traceId}")
    public ResponseEntity<AuditTrace> getTrace(@PathVariable String traceId, @CurrentActor Actor actor) {
        require(actor, Permission.VIEW_AUDIT);
        return auditLogService.findTrace(traceId)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    @GetMapping("/traces/{traceId}/retrospective")
    public ResponseEntity<TraceRetrospective> retrospective(@PathVariable String traceId, @CurrentActor Actor actor) {
        require(actor, Permission.VIEW_AUDIT);
        return auditLogService.findTrace(traceId)
                .map(retrospectiveService::analyze)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    private void require(Actor actor, Permission permission) {
        if (actor == null || !actor.hasPermission(permission)) {
            throw new SecurityException("actor is not allowed to access audit data");
        }
    }
}
