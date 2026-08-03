package com.cup.opsagent.safety.validation;

import com.cup.opsagent.tool.core.ToolDefinition;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

@Component
public class ToolArgumentValidator {

    private static final Pattern INTERFACE_NAME = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9_.:-]{0,31}$");

    public ToolArgumentValidationResult validate(ToolDefinition definition, Map<String, Object> arguments) {
        if (definition == null) {
            return denied("ARG-TOOL-UNKNOWN", "registered tool definition is required");
        }
        Map<String, Object> args = arguments == null ? Map.of() : arguments;
        ToolArgumentValidationResult primitive = validatePrimitiveArguments(args);
        if (!primitive.valid()) {
            return primitive;
        }
        return switch (definition.name()) {
            case "inspect_process" -> process(args);
            case "inspect_network" -> network(args);
            case "inspect_logs" -> logs(args);
            case "inspect_services" -> services(args);
            case "inspect_resources" -> operationFields(args, Set.of("operation"));
            case "inspect_filesystem" -> filesystem(args);
            case "inspect_containers" -> containers(args);
            case "inspect_security" -> security(args);
            case "restart_service", "get_service_status" -> serviceRequired(args);
            default -> ToolArgumentValidationResult.allowed();
        };
    }

    private ToolArgumentValidationResult process(Map<String, Object> args) {
        return switch (operation(args)) {
            case "LIST", "TREE" -> operationFields(args, Set.of("operation"));
            case "DETAIL", "OPEN_FILES" -> required(args, "pid", Set.of("operation", "pid"));
            case "PORT_OWNER" -> required(args, "port", Set.of("operation", "port"));
            default -> denied("ARG-OPERATION-UNSUPPORTED", "process operation is unsupported");
        };
    }

    private ToolArgumentValidationResult network(Map<String, Object> args) {
        return switch (operation(args)) {
            case "SOCKET_OWNER" -> required(args, "port", Set.of("operation", "port"));
            case "INTERFACES" -> operationFields(args, Set.of("operation", "interfaceName"));
            case "LISTENING", "CONNECTIONS", "ROUTES", "DNS" -> operationFields(args, Set.of("operation"));
            default -> denied("ARG-OPERATION-UNSUPPORTED", "network operation is unsupported");
        };
    }

    private ToolArgumentValidationResult logs(Map<String, Object> args) {
        Set<String> common = Set.of("operation", "minutes", "lines");
        if ("SERVICE".equals(operation(args))) {
            return required(args, "serviceName", Set.of("operation", "serviceName", "minutes", "lines"));
        }
        if (Set.of("SYSTEM_ERRORS", "BOOT_ERRORS", "KERNEL").contains(operation(args))) {
            return operationFields(args, common);
        }
        return denied("ARG-OPERATION-UNSUPPORTED", "log operation is unsupported");
    }

    private ToolArgumentValidationResult services(Map<String, Object> args) {
        if ("FAILED".equals(operation(args))) {
            return operationFields(args, Set.of("operation"));
        }
        if (Set.of("STATUS", "DEPENDENCIES", "PROPERTIES").contains(operation(args))) {
            return required(args, "serviceName", Set.of("operation", "serviceName"));
        }
        return denied("ARG-OPERATION-UNSUPPORTED", "service operation is unsupported");
    }

    private ToolArgumentValidationResult filesystem(Map<String, Object> args) {
        if ("DIRECTORY_USAGE".equals(operation(args))) {
            return required(args, "scope", Set.of("operation", "scope"));
        }
        if (Set.of("FILESYSTEMS", "INODES", "MOUNTS").contains(operation(args))) {
            return operationFields(args, Set.of("operation"));
        }
        return denied("ARG-OPERATION-UNSUPPORTED", "filesystem operation is unsupported");
    }

    private ToolArgumentValidationResult containers(Map<String, Object> args) {
        if (Set.of("LIST", "HEALTH", "RESOURCES", "IMAGES").contains(operation(args))) {
            return operationFields(args, Set.of("operation"));
        }
        return denied("ARG-OPERATION-UNSUPPORTED", "container operation is unsupported");
    }

    private ToolArgumentValidationResult security(Map<String, Object> args) {
        if (Set.of("LOGIN_FAILURES", "SUDO_ACTIVITY").contains(operation(args))) {
            return operationFields(args, Set.of("operation", "minutes", "lines"));
        }
        if (Set.of("FIREWALL", "MAC_STATUS").contains(operation(args))) {
            return operationFields(args, Set.of("operation"));
        }
        return denied("ARG-OPERATION-UNSUPPORTED", "security operation is unsupported");
    }

    private ToolArgumentValidationResult validatePrimitiveArguments(Map<String, Object> args) {
        if (args.containsKey("serviceName") && ServiceNameValidator.extract(args.get("serviceName")).isEmpty()) {
            return denied("ARG-SERVICE-NAME", "serviceName is outside the server allowlist syntax");
        }
        if (args.containsKey("pid") && NumericArgumentValidator.integerInRange(args.get("pid"), 1, 4_194_304).isEmpty()) {
            return denied("ARG-PID", "pid is outside the allowed range");
        }
        if (args.containsKey("port") && NumericArgumentValidator.integerInRange(args.get("port"), 1, 65_535).isEmpty()) {
            return denied("ARG-PORT", "port is outside the allowed range");
        }
        if (args.containsKey("interfaceName") && (!(args.get("interfaceName") instanceof String value)
                || !INTERFACE_NAME.matcher(value).matches())) {
            return denied("ARG-INTERFACE-NAME", "interfaceName is outside the server allowlist syntax");
        }
        if (args.containsKey("scope") && (!(args.get("scope") instanceof String value)
                || !Set.of("VAR", "OPT", "HOME", "TMP").contains(value))) {
            return denied("ARG-SCOPE", "scope is outside the fixed directory allowlist");
        }
        return ToolArgumentValidationResult.allowed();
    }

    private ToolArgumentValidationResult serviceRequired(Map<String, Object> args) {
        return required(args, "serviceName", Set.of("serviceName"));
    }

    private ToolArgumentValidationResult required(Map<String, Object> args, String key, Set<String> allowed) {
        if (!args.containsKey(key)) {
            return denied("ARG-REQUIRED", key + " is required for the selected operation");
        }
        return operationFields(args, allowed);
    }

    private ToolArgumentValidationResult operationFields(Map<String, Object> args, Set<String> allowed) {
        if (args.keySet().stream().anyMatch(key -> !allowed.contains(key))) {
            return denied("ARG-OPERATION-FIELDS", "arguments are not valid for the selected operation");
        }
        return ToolArgumentValidationResult.allowed();
    }

    private String operation(Map<String, Object> args) {
        return args.get("operation") instanceof String operation ? operation : "";
    }

    private ToolArgumentValidationResult denied(String ruleId, String reason) {
        return ToolArgumentValidationResult.denied(ruleId, reason);
    }
}
