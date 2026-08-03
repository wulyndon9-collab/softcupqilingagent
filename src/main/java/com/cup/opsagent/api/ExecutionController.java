package com.cup.opsagent.api;

import com.cup.opsagent.auth.Actor;
import com.cup.opsagent.auth.ActorType;
import com.cup.opsagent.auth.CurrentActor;
import com.cup.opsagent.auth.Permission;
import com.cup.opsagent.execution.ExecutionCoordinator;
import com.cup.opsagent.execution.ExecutionRecord;
import com.cup.opsagent.execution.RecoveryResolution;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;

@RestController
@RequestMapping("/api/executions")
public class ExecutionController {

    private final ExecutionCoordinator coordinator;

    public ExecutionController(ExecutionCoordinator coordinator) {
        this.coordinator = coordinator;
    }

    @GetMapping("/{executionId}")
    public ExecutionResponse get(@PathVariable String executionId, @CurrentActor Actor actor) {
        requirePermission(actor, Permission.VIEW_EXECUTION);
        return coordinator.find(executionId)
                .map(ExecutionResponse::from)
                .orElseThrow(() -> new java.util.NoSuchElementException("execution not found"));
    }

    @PostMapping("/{executionId}/cancel")
    public ExecutionResponse cancel(
            @PathVariable String executionId,
            @Valid @RequestBody CancellationRequest request,
            @CurrentActor Actor actor
    ) {
        requirePermission(actor, Permission.CANCEL_EXECUTION);
        return ExecutionResponse.from(coordinator.cancel(
                executionId, actor.actorId(), request.reason()));
    }

    @PostMapping("/{executionId}/recover")
    public ExecutionResponse recover(
            @PathVariable String executionId,
            @Valid @RequestBody RecoveryRequest request,
            @CurrentActor Actor actor
    ) {
        requirePermission(actor, Permission.RECOVER_EXECUTION);
        if (actor.actorType() != ActorType.HUMAN) {
            throw new SecurityException("only a human recovery administrator can resolve uncertain execution state");
        }
        return ExecutionResponse.from(coordinator.resolveRecovery(
                executionId, request.resolution(), actor.actorId(), request.reason()));
    }

    private void requirePermission(Actor actor, Permission permission) {
        if (actor == null || "demo-anonymous".equals(actor.actorId()) || !actor.hasPermission(permission)) {
            throw new SecurityException("actor is not allowed to manage execution state");
        }
    }

    public record CancellationRequest(
            @NotBlank @Size(min = 3, max = 500) String reason
    ) {
    }

    public record RecoveryRequest(
            @NotNull RecoveryResolution resolution,
            @NotBlank @Size(min = 3, max = 500) String reason
    ) {
    }

    public record ExecutionResponse(
            String executionId,
            String leaseId,
            String approvalId,
            String traceId,
            String toolName,
            String idempotency,
            String status,
            String workerId,
            Instant createdAt,
            Instant updatedAt,
            Instant startedAt,
            Instant completedAt,
            Boolean executionSuccess,
            Boolean verified,
            String failureCode,
            String verificationReason,
            String recoveryReason
    ) {
        static ExecutionResponse from(ExecutionRecord execution) {
            return new ExecutionResponse(
                    execution.executionId(), execution.leaseId(), execution.approvalId(), execution.traceId(),
                    execution.toolName(), execution.idempotency().name(), execution.status().name(),
                    execution.workerId(), execution.createdAt(), execution.updatedAt(), execution.startedAt(),
                    execution.completedAt(), execution.executionSuccess(), execution.verified(),
                    execution.failureCode(), execution.verificationReason(), execution.recoveryReason());
        }
    }
}
