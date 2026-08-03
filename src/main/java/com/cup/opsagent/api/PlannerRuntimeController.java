package com.cup.opsagent.api;

import com.cup.opsagent.audit.AuditEvent;
import com.cup.opsagent.audit.AuditEventType;
import com.cup.opsagent.audit.AuditLogService;
import com.cup.opsagent.audit.AuditTrace;
import com.cup.opsagent.auth.Actor;
import com.cup.opsagent.auth.CurrentActor;
import com.cup.opsagent.auth.Permission;
import com.cup.opsagent.planner.runtime.PlannerModeSwitchResult;
import com.cup.opsagent.planner.runtime.PlannerRuntimeMode;
import com.cup.opsagent.planner.runtime.PlannerRuntimeStatus;
import com.cup.opsagent.planner.runtime.RuntimeTaskPlanner;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

@RestController
@RequestMapping("/api/system/planner")
public class PlannerRuntimeController {

    private final RuntimeTaskPlanner runtimeTaskPlanner;
    private final AuditLogService auditLogService;

    public PlannerRuntimeController(RuntimeTaskPlanner runtimeTaskPlanner, AuditLogService auditLogService) {
        this.runtimeTaskPlanner = runtimeTaskPlanner;
        this.auditLogService = auditLogService;
    }

    @GetMapping
    public PlannerRuntimeStatus status() {
        return runtimeTaskPlanner.status();
    }

    @PutMapping
    public PlannerRuntimeStatus switchMode(
            @Valid @RequestBody PlannerModeRequest request,
            @CurrentActor Actor actor
    ) {
        if (!actor.hasPermission(Permission.MANAGE_AGENT_CONFIGURATION)) {
            throw new SecurityException("MANAGE_AGENT_CONFIGURATION permission is required");
        }

        AuditTrace trace = auditLogService.startTrace(
                "planner runtime mode change to " + request.mode().name()
        );
        String traceId = trace.getTraceId();
        PlannerRuntimeStatus before = runtimeTaskPlanner.status();
        auditLogService.append(traceId, AuditEvent.success(
                traceId,
                AuditEventType.PLANNER_MODE_CHANGE_REQUESTED,
                payload(
                        "actorId", actor.actorId(),
                        "fromMode", before.activeMode().name(),
                        "targetMode", request.mode().name(),
                        "generation", before.generation()
                )
        ));

        try {
            PlannerModeSwitchResult result = runtimeTaskPlanner.switchMode(request.mode(), actor.actorId());
            PlannerRuntimeStatus current = result.current();
            auditLogService.append(traceId, AuditEvent.success(
                    traceId,
                    AuditEventType.PLANNER_MODE_CHANGED,
                    payload(
                            "actorId", actor.actorId(),
                            "fromMode", result.previous().mode().name(),
                            "activeMode", current.activeMode().name(),
                            "provider", current.activeProvider(),
                            "model", current.activeModel(),
                            "generation", current.generation(),
                            "changed", result.changed()
                    )
            ));
            auditLogService.finish(traceId, "SUCCESS", "planner runtime mode is " + current.activeMode().name());
            return current;
        } catch (RuntimeException exception) {
            auditLogService.append(traceId, AuditEvent.failure(
                    traceId,
                    AuditEventType.PLANNER_MODE_CHANGE_REJECTED,
                    payload(
                            "actorId", actor.actorId(),
                            "fromMode", before.activeMode().name(),
                            "targetMode", request.mode().name(),
                            "generation", before.generation()
                    ),
                    exception.getMessage()
            ));
            auditLogService.finish(traceId, "REJECTED", "planner runtime mode change was rejected");
            throw exception;
        }
    }

    private Map<String, Object> payload(Object... entries) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (int index = 0; index + 1 < entries.length; index += 2) {
            result.put(String.valueOf(entries[index]), entries[index + 1] == null ? "" : entries[index + 1]);
        }
        return Map.copyOf(result);
    }

    public record PlannerModeRequest(@NotNull PlannerRuntimeMode mode) {
    }
}
