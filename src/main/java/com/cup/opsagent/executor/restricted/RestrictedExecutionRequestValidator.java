package com.cup.opsagent.executor.restricted;

import com.cup.opsagent.approval.ActionHasher;
import com.cup.opsagent.tool.core.RiskLevel;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;

final class RestrictedExecutionRequestValidator {

    private static final Duration MAX_FUTURE_EXPIRY = Duration.ofMinutes(5);

    private RestrictedExecutionRequestValidator() {
    }

    static String validate(RestrictedExecutionRequest request, Instant now, boolean privileged) {
        if (request == null || request.operationId() == null || request.toolName() == null
                || request.toolName().isBlank()) {
            return "restricted request identity is incomplete";
        }
        if (!expectedTool(request.operationId()).equals(request.toolName())) {
            return "restricted request operation and tool mismatch";
        }
        RiskLevel expectedRisk = privileged ? RiskLevel.MEDIUM : RiskLevel.LOW;
        if (request.riskLevel() != expectedRisk) {
            return "restricted request risk mismatch";
        }
        if (!"1.0.0".equals(request.toolVersion())) {
            return "restricted request tool version mismatch";
        }
        if (request.executionId() == null
                || !request.executionId().matches("^[A-Za-z0-9][A-Za-z0-9._:-]{0,127}$")) {
            return "restricted request executionId is invalid";
        }
        if (request.hostId() == null || !request.hostId().matches("^host-[a-f0-9]{24}$")) {
            return "restricted request hostId is invalid";
        }
        if (request.expiresAt() == null || !now.isBefore(request.expiresAt())
                || request.expiresAt().isAfter(now.plus(MAX_FUTURE_EXPIRY))) {
            return "restricted request expiry is invalid";
        }
        if (request.timeoutMs() <= 0 || request.timeoutMs() > 30_000
                || request.outputLimitBytes() <= 0 || request.outputLimitBytes() > 262_144) {
            return "restricted request execution limits are invalid";
        }
        String expected = ActionHasher.hash(request.toolName(), request.arguments(), request.riskLevel());
        if (!MessageDigest.isEqual(expected.getBytes(StandardCharsets.US_ASCII),
                String.valueOf(request.actionHash()).getBytes(StandardCharsets.US_ASCII))) {
            return "restricted request actionHash mismatch";
        }
        if (privileged && (request.capability() == null
                || !request.capability().matches("^[A-Za-z0-9._:-]{16,512}$"))) {
            return "restricted privileged request capability is missing";
        }
        if (!privileged && request.capability() != null && !request.capability().isBlank()) {
            return "restricted read-only request must not carry a capability";
        }
        return null;
    }

    private static String expectedTool(RestrictedOperationId operationId) {
        return switch (operationId) {
            case PROCESS_LIST, PROCESS_DETAIL, PROCESS_PORT_OWNER, PROCESS_TREE, PROCESS_OPEN_FILES ->
                    "inspect_process";
            case NETWORK_LISTENING, NETWORK_CONNECTIONS, NETWORK_SOCKET_OWNER, NETWORK_INTERFACES,
                    NETWORK_ROUTES, NETWORK_DNS -> "inspect_network";
            case LOG_SERVICE, LOG_SYSTEM_ERRORS, LOG_BOOT_ERRORS, LOG_KERNEL -> "inspect_logs";
            case SERVICE_STATUS, SERVICE_FAILED, SERVICE_DEPENDENCIES, SERVICE_PROPERTIES -> "inspect_services";
            case RESOURCE_CPU, RESOURCE_MEMORY, RESOURCE_LOAD, RESOURCE_DISK, RESOURCE_INODES, RESOURCE_MOUNTS ->
                    "inspect_resources";
            case FILESYSTEM_USAGE, FILESYSTEM_INODES, FILESYSTEM_MOUNTS, FILESYSTEM_DIRECTORY_USAGE ->
                    "inspect_filesystem";
            case CONTAINER_LIST, CONTAINER_HEALTH, CONTAINER_RESOURCES, CONTAINER_IMAGES ->
                    "inspect_containers";
            case SECURITY_LOGIN_FAILURES, SECURITY_SUDO_ACTIVITY, SECURITY_FIREWALL, SECURITY_MAC_STATUS ->
                    "inspect_security";
            case SERVICE_RESTART -> "restart_service";
        };
    }
}
