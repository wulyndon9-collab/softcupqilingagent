package com.cup.opsagent.executor.restricted;

import com.cup.opsagent.os.CommandCapability;
import com.cup.opsagent.os.OperatingSystemCapabilities;
import com.cup.opsagent.safety.validation.NumericArgumentValidator;
import com.cup.opsagent.safety.validation.ServiceNameValidator;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

@Component
public class RestrictedOperationCatalog {

    private static final Pattern INTERFACE_NAME = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9_.:-]{0,31}$");

    RestrictedCommandPlan build(RestrictedOperationId id, Map<String, Object> arguments, OperatingSystemCapabilities capabilities) {
        Map<String, Object> args = arguments == null ? Map.of() : arguments;
        return switch (id) {
            case PROCESS_LIST -> plan(command(capabilities, "ps"), false, args, Set.of(),
                    "-eo", "pid,ppid,user,stat,comm,%cpu,%mem", "--sort=-%cpu");
            case PROCESS_DETAIL -> plan(command(capabilities, "ps"), false, args, Set.of("pid"),
                    "-p", String.valueOf(pid(args)), "-o", "pid,ppid,user,uid,gid,stat,lstart,etime,comm,args");
            case PROCESS_PORT_OWNER, NETWORK_SOCKET_OWNER -> socketOwner(args, capabilities);
            case PROCESS_TREE -> plan(command(capabilities, "ps"), false, args, Set.of(),
                    "-eo", "pid,ppid,user,stat,comm", "--forest");
            case PROCESS_OPEN_FILES -> plan(command(capabilities, "lsof"), false, args, Set.of("pid"),
                    "-nP", "-p", String.valueOf(pid(args)));
            case NETWORK_LISTENING -> network(capabilities, args, true);
            case NETWORK_CONNECTIONS -> network(capabilities, args, false);
            case NETWORK_INTERFACES -> networkInterfaces(args, capabilities);
            case NETWORK_ROUTES -> plan(command(capabilities, "ip"), false, args, Set.of(), "route", "show");
            case NETWORK_DNS -> plan(command(capabilities, "resolvectl"), false, args, Set.of(), "status");
            case LOG_SERVICE -> journal(args, capabilities, "--unit", service(args));
            case LOG_SYSTEM_ERRORS -> journal(args, capabilities, "--priority", "0..3");
            case LOG_BOOT_ERRORS -> journal(args, capabilities, "--boot", "--priority", "0..3");
            case LOG_KERNEL -> journal(args, capabilities, "--dmesg");
            case SERVICE_STATUS -> serviceStatus(args, capabilities);
            case SERVICE_FAILED -> plan(systemctl(capabilities), false, args, Set.of(), "--no-pager", "--failed", "--no-legend");
            case SERVICE_DEPENDENCIES -> plan(systemctl(capabilities), false, args, Set.of("serviceName"),
                    "--no-pager", "list-dependencies", "--", service(args));
            case SERVICE_PROPERTIES -> plan(systemctl(capabilities), false, args, Set.of("serviceName"),
                    "--no-pager", "show", "--property=Id,LoadState,ActiveState,SubState,UnitFileState,MainPID,ExecMainStatus", "--", service(args));
            case RESOURCE_CPU -> plan(command(capabilities, "ps"), false, args, Set.of(),
                    "-eo", "pid,comm,%cpu", "--sort=-%cpu");
            case RESOURCE_MEMORY -> plan(command(capabilities, "free"), false, args, Set.of(), "--bytes", "--wide");
            case RESOURCE_LOAD -> plan(command(capabilities, "uptime"), false, args, Set.of());
            case RESOURCE_DISK -> plan(command(capabilities, "df"), false, args, Set.of(), "-P", "-B1");
            case RESOURCE_INODES -> plan(command(capabilities, "df"), false, args, Set.of(), "-Pi");
            case RESOURCE_MOUNTS -> plan(command(capabilities, "df"), false, args, Set.of(), "-PT", "-B1");
            case FILESYSTEM_USAGE -> plan(command(capabilities, "df"), false, args, Set.of(), "-PT", "-B1");
            case FILESYSTEM_INODES -> plan(command(capabilities, "df"), false, args, Set.of(), "-Pi");
            case FILESYSTEM_MOUNTS -> plan(command(capabilities, "findmnt"), false, args, Set.of(),
                    "--noheadings", "--raw", "--output", "TARGET,SOURCE,FSTYPE,OPTIONS");
            case FILESYSTEM_DIRECTORY_USAGE -> directoryUsage(args, capabilities);
            case CONTAINER_LIST -> container(capabilities, args, "ps", "--all", "--no-trunc");
            case CONTAINER_HEALTH -> container(capabilities, args, "ps", "--all", "--no-trunc",
                    "--filter", "health=unhealthy");
            case CONTAINER_RESOURCES -> container(capabilities, args, "stats", "--no-stream", "--all");
            case CONTAINER_IMAGES -> container(capabilities, args, "image", "ls", "--no-trunc");
            case SECURITY_LOGIN_FAILURES -> journal(args, capabilities,
                    "--grep=Failed password|authentication failure|Invalid user", "_COMM=sshd");
            case SECURITY_SUDO_ACTIVITY -> journal(args, capabilities, "_COMM=sudo");
            case SECURITY_FIREWALL -> firewall(args, capabilities);
            case SECURITY_MAC_STATUS -> mandatoryAccessControl(args, capabilities);
            case SERVICE_RESTART -> plan(systemctl(capabilities), true, args, Set.of("serviceName"),
                    "restart", "--", service(args));
        };
    }

    boolean privileged(RestrictedOperationId id) {
        return id == RestrictedOperationId.SERVICE_RESTART;
    }

    private RestrictedCommandPlan journal(
            Map<String, Object> args,
            OperatingSystemCapabilities capabilities,
            String... fixedSelector
    ) {
        Set<String> allowed = fixedSelector.length > 0 && "--unit".equals(fixedSelector[0])
                ? Set.of("serviceName", "minutes", "lines") : Set.of("minutes", "lines");
        requireOnly(args, allowed);
        int minutes = integer(args.getOrDefault("minutes", 15), 1, 1440, "minutes");
        int lines = integer(args.getOrDefault("lines", 100), 1, 500, "lines");
        List<String> argv = new java.util.ArrayList<>();
        argv.add(command(capabilities, "journalctl"));
        argv.add("--no-pager");
        argv.add("--output=short-iso");
        argv.add("--since=-" + minutes + "min");
        argv.add("--lines=" + lines);
        argv.addAll(List.of(fixedSelector));
        return new RestrictedCommandPlan(argv, false);
    }

    private RestrictedCommandPlan network(OperatingSystemCapabilities capabilities, Map<String, Object> args, boolean listening) {
        requireOnly(args, Set.of());
        if (capabilities.command("ss").isPresent()) {
            return new RestrictedCommandPlan(List.of(command(capabilities, "ss"), listening ? "-ltnup" : "-tunap"), false);
        }
        return new RestrictedCommandPlan(List.of(command(capabilities, "netstat"), listening ? "-ltnup" : "-tunap"), false);
    }

    private RestrictedCommandPlan networkInterfaces(Map<String, Object> args, OperatingSystemCapabilities capabilities) {
        requireOnly(args, Set.of("interfaceName"));
        List<String> argv = new java.util.ArrayList<>(List.of(command(capabilities, "ip"), "-details", "address", "show"));
        if (args.containsKey("interfaceName")) {
            Object raw = args.get("interfaceName");
            if (!(raw instanceof String name) || !INTERFACE_NAME.matcher(name).matches()) {
                throw new IllegalArgumentException("interfaceName is invalid");
            }
            argv.add("dev");
            argv.add(name);
        }
        return new RestrictedCommandPlan(argv, false);
    }

    private RestrictedCommandPlan directoryUsage(
            Map<String, Object> args,
            OperatingSystemCapabilities capabilities
    ) {
        requireOnly(args, Set.of("scope"));
        Object rawScope = args.get("scope");
        if (!(rawScope instanceof String scope)) {
            throw new IllegalArgumentException("scope is required");
        }
        String directory = switch (scope) {
            case "VAR" -> "/var";
            case "OPT" -> "/opt";
            case "HOME" -> "/home";
            case "TMP" -> "/tmp";
            default -> throw new IllegalArgumentException("scope is invalid");
        };
        return new RestrictedCommandPlan(List.of(
                command(capabilities, "du"), "-x", "-B1", "--max-depth=1", "--", directory), false);
    }

    private RestrictedCommandPlan container(
            OperatingSystemCapabilities capabilities,
            Map<String, Object> args,
            String... fixedArgs
    ) {
        requireOnly(args, Set.of());
        String executable = capabilities.command("docker")
                .or(() -> capabilities.command("podman"))
                .map(CommandCapability::absolutePath)
                .filter(path -> path.startsWith("/"))
                .orElseThrow(() -> new CapabilityUnavailableException("docker and podman are unavailable"));
        return new RestrictedCommandPlan(
                java.util.stream.Stream.concat(java.util.stream.Stream.of(executable), List.of(fixedArgs).stream())
                        .toList(), false);
    }

    private RestrictedCommandPlan firewall(Map<String, Object> args, OperatingSystemCapabilities capabilities) {
        requireOnly(args, Set.of());
        if (capabilities.command("firewall-cmd").isPresent()) {
            return new RestrictedCommandPlan(List.of(
                    command(capabilities, "firewall-cmd"), "--list-all"), false);
        }
        if (capabilities.command("nft").isPresent()) {
            return new RestrictedCommandPlan(List.of(
                    command(capabilities, "nft"), "--numeric", "list", "ruleset"), false);
        }
        throw new CapabilityUnavailableException("firewall-cmd and nft are unavailable");
    }

    private RestrictedCommandPlan mandatoryAccessControl(
            Map<String, Object> args,
            OperatingSystemCapabilities capabilities
    ) {
        requireOnly(args, Set.of());
        if (capabilities.command("getenforce").isPresent()) {
            return new RestrictedCommandPlan(List.of(command(capabilities, "getenforce")), false);
        }
        if (capabilities.command("apparmor_status").isPresent()) {
            return new RestrictedCommandPlan(List.of(command(capabilities, "apparmor_status")), false);
        }
        throw new CapabilityUnavailableException("SELinux and AppArmor status commands are unavailable");
    }

    private RestrictedCommandPlan socketOwner(Map<String, Object> args, OperatingSystemCapabilities capabilities) {
        requireOnly(args, Set.of("port"));
        int port = integer(args.get("port"), 1, 65535, "port");
        if (capabilities.command("ss").isPresent()) {
            return new RestrictedCommandPlan(List.of(command(capabilities, "ss"), "-ltnp", "sport", "=", ":" + port), false);
        }
        return new RestrictedCommandPlan(List.of(command(capabilities, "netstat"), "-ltnp"), false);
    }

    private RestrictedCommandPlan serviceStatus(Map<String, Object> args, OperatingSystemCapabilities capabilities) {
        requireOnly(args, Set.of("serviceName"));
        String service = service(args);
        if (capabilities.systemd() && capabilities.command("systemctl").isPresent()) {
            return new RestrictedCommandPlan(List.of(systemctl(capabilities), "--no-pager", "show",
                    "--property=Id,LoadState,ActiveState,SubState,UnitFileState,MainPID,ExecMainStatus", "--", service), false);
        }
        if (capabilities.command("service").isPresent()) {
            return new RestrictedCommandPlan(List.of(command(capabilities, "service"), service, "status"), false);
        }
        throw new CapabilityUnavailableException("systemctl and service are unavailable");
    }

    private RestrictedCommandPlan plan(
            String command,
            boolean privileged,
            Map<String, Object> args,
            Set<String> allowed,
            String... fixedArgs
    ) {
        requireOnly(args, allowed);
        List<String> argv = new java.util.ArrayList<>();
        argv.add(command);
        argv.addAll(List.of(fixedArgs));
        return new RestrictedCommandPlan(argv, privileged);
    }

    private String command(OperatingSystemCapabilities capabilities, String name) {
        return capabilities.command(name).map(CommandCapability::absolutePath)
                .filter(path -> path.startsWith("/"))
                .orElseThrow(() -> new CapabilityUnavailableException(name + " is unavailable"));
    }

    private String systemctl(OperatingSystemCapabilities capabilities) {
        if (!capabilities.systemd()) {
            throw new CapabilityUnavailableException("systemd is unavailable");
        }
        return command(capabilities, "systemctl");
    }

    private int pid(Map<String, Object> args) {
        return integer(args.get("pid"), 1, 4_194_304, "pid");
    }

    private int integer(Object value, int minimum, int maximum, String name) {
        return NumericArgumentValidator.integerInRange(value, minimum, maximum)
                .orElseThrow(() -> new IllegalArgumentException(name + " is outside the allowed range"));
    }

    private String service(Map<String, Object> args) {
        return ServiceNameValidator.extract(args.get("serviceName"))
                .orElseThrow(() -> new IllegalArgumentException("serviceName is invalid"));
    }

    private void requireOnly(Map<String, Object> args, Set<String> allowed) {
        List<String> extra = args.keySet().stream().filter(key -> !allowed.contains(key)).sorted().toList();
        if (!extra.isEmpty()) {
            throw new IllegalArgumentException("unexpected operation arguments: " + extra);
        }
    }
}
