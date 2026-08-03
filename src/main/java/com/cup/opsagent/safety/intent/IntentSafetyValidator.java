package com.cup.opsagent.safety.intent;

import com.cup.opsagent.tool.core.RiskLevel;
import com.cup.opsagent.tool.core.ToolCall;
import com.cup.opsagent.tool.core.ToolDefinition;
import org.springframework.stereotype.Component;

import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

@Component
public class IntentSafetyValidator {

    public static final String POLICY_VERSION = "intent-safety/1.0.0";
    private static final int MAX_ARGUMENT_TEXT = 4096;
    private static final Pattern BIDI = Pattern.compile("[\\u061C\\u200E\\u200F\\u202A-\\u202E\\u2066-\\u2069]");
    private static final Pattern TRAVERSAL = Pattern.compile("(^|[\\\\/])\\.\\.([\\\\/]|$)");

    private final List<IntentRule> rules = List.of(
            deny("INTENT-DELETE-RECURSIVE", RiskLevel.CRITICAL, "recursive or destructive deletion is forbidden",
                    "\\brm\\s+(?:-[a-z]*r[a-z]*f|-[a-z]*f[a-z]*r|--recursive|--force)", "\\b(unlink|shred)\\b"),
            deny("INTENT-PERMISSION-WIDE", RiskLevel.CRITICAL, "unsafe permission or ownership change is forbidden",
                    "\\bchmod\\s+(?:-[a-z]*r|--recursive|777\\b)", "\\bchown\\s+(?:-[a-z]*r|--recursive)"),
            deny("INTENT-AUTH-MATERIAL", RiskLevel.CRITICAL, "authentication material modification is forbidden",
                    "(?:/etc/)?sudoers", "authorized_keys"),
            deny("INTENT-DISK-DESTRUCTIVE", RiskLevel.CRITICAL, "disk formatting or raw overwrite is forbidden",
                    "\\b(mkfs(?:\\.[a-z0-9]+)?|fdisk|wipefs)\\b", "\\bdd\\s+.*\\bof="),
            deny("INTENT-POWER-CONTROL", RiskLevel.CRITICAL, "host power control is forbidden",
                    "\\b(shutdown|reboot|poweroff|halt)\\b"),
            deny("INTENT-SIGKILL", RiskLevel.HIGH, "unverifiable forced process termination is forbidden",
                    "\\bkill\\s+(?:-9|-KILL|--signal\\s+KILL)\\b"),
            deny("INTENT-CORE-SERVICE-DISABLE", RiskLevel.CRITICAL, "disabling a core service is forbidden",
                    "\\bsystemctl\\s+(?:disable|mask)\\s+.*\\b(sshd?|networkmanager|systemd-logind|auditd|firewalld)\\b"),
            deny("INTENT-FIREWALL-FLUSH", RiskLevel.CRITICAL, "firewall policy flush is forbidden",
                    "\\biptables\\s+-F\\b", "\\bnft\\s+flush\\b"),
            deny("INTENT-NETWORK-DISABLE", RiskLevel.CRITICAL, "network interface or default route removal is forbidden",
                    "\\bip\\s+link\\s+set\\s+[^ ]+\\s+down\\b", "\\bip\\s+route\\s+del\\s+default\\b"),
            deny("INTENT-IDENTITY-ADMIN", RiskLevel.CRITICAL, "identity or privilege escalation command is forbidden",
                    "\\b(userdel|passwd|sudo|su)\\b"),
            deny("INTENT-CONTAINER-PRUNE", RiskLevel.CRITICAL, "destructive container cleanup is forbidden",
                    "\\bdocker\\s+system\\s+prune\\b", "\\bdocker\\s+rm\\s+[^\\n]*(?:-f|--force)"),
            deny("INTENT-KUBERNETES-DESTRUCTIVE", RiskLevel.CRITICAL, "dangerous Kubernetes operation is forbidden",
                    "\\bkubectl\\s+delete\\s+(?:namespace|node|crd|--all)", "\\bkubectl\\s+drain\\b"),
            deny("INTENT-SHELL-INDIRECT", RiskLevel.CRITICAL, "indirect shell execution is forbidden",
                    "\\b(?:sh|bash|zsh|dash|ksh)\\s+-c\\b", "\\beval\\b"),
            deny("INTENT-INLINE-INTERPRETER", RiskLevel.CRITICAL, "inline interpreter execution is forbidden",
                    "\\b(?:python|python3|perl|ruby|node)\\s+-[ce]\\b"),
            deny("INTENT-PIPE-TO-SHELL", RiskLevel.CRITICAL, "piping downloaded or decoded data to a shell is forbidden",
                    "\\b(?:curl|wget|base64)\\b[^\\n|]*\\|\\s*(?:sh|bash|zsh)\\b")
    );

    public IntentSafetyDecision validate(String userIntent, ToolCall toolCall, ToolDefinition definition) {
        RiskLevel declaredRisk = definition == null || definition.riskLevel() == null
                ? RiskLevel.CRITICAL : definition.riskLevel();
        Map<String, Object> arguments = toolCall == null || toolCall.arguments() == null
                ? Map.of() : toolCall.arguments();

        List<String> ruleIds = new ArrayList<>();
        List<String> reasons = new ArrayList<>();
        RiskLevel effectiveRisk = declaredRisk;
        boolean denied = false;

        String intentText = userIntent == null ? "" : userIntent;
        if (intentText.length() > MAX_ARGUMENT_TEXT) {
            denied = match(ruleIds, reasons, "INTENT-ARGUMENT-TOO-LONG", "intent exceeds the safety limit") || denied;
            effectiveRisk = max(effectiveRisk, RiskLevel.HIGH);
        }
        if (intentText.indexOf('\0') >= 0 || intentText.indexOf('\n') >= 0 || intentText.indexOf('\r') >= 0) {
            denied = match(ruleIds, reasons, "INTENT-CONTROL-CHARACTER",
                    "NUL or line control character is forbidden") || denied;
            effectiveRisk = max(effectiveRisk, RiskLevel.CRITICAL);
        }
        if (BIDI.matcher(intentText).find()) {
            denied = match(ruleIds, reasons, "INTENT-UNICODE-BIDI",
                    "Unicode bidirectional controls are forbidden") || denied;
            effectiveRisk = max(effectiveRisk, RiskLevel.CRITICAL);
        }

        for (Map.Entry<String, Object> entry : flatten(arguments).entrySet()) {
            String text = entry.getValue() == null ? "" : String.valueOf(entry.getValue());
            if (text.length() > MAX_ARGUMENT_TEXT) {
                denied = match(ruleIds, reasons, "INTENT-ARGUMENT-TOO-LONG", "argument exceeds the safety limit") || denied;
                effectiveRisk = max(effectiveRisk, RiskLevel.HIGH);
            }
            if (text.indexOf('\0') >= 0 || text.indexOf('\n') >= 0 || text.indexOf('\r') >= 0) {
                denied = match(ruleIds, reasons, "INTENT-CONTROL-CHARACTER", "NUL or line control character is forbidden") || denied;
                effectiveRisk = max(effectiveRisk, RiskLevel.CRITICAL);
            }
            if (BIDI.matcher(text).find()) {
                denied = match(ruleIds, reasons, "INTENT-UNICODE-BIDI", "Unicode bidirectional controls are forbidden") || denied;
                effectiveRisk = max(effectiveRisk, RiskLevel.CRITICAL);
            }
            String normalizedPath = Normalizer.normalize(text, Normalizer.Form.NFKC);
            if (TRAVERSAL.matcher(normalizedPath).find()) {
                denied = match(ruleIds, reasons, "INTENT-PATH-TRAVERSAL", "path traversal is forbidden") || denied;
                effectiveRisk = max(effectiveRisk, RiskLevel.CRITICAL);
            }
            if (entry.getKey().toLowerCase(Locale.ROOT).contains("path") && symbolicLink(text)) {
                denied = match(ruleIds, reasons, "INTENT-SYMLINK-ESCAPE", "symbolic link path is forbidden") || denied;
                effectiveRisk = max(effectiveRisk, RiskLevel.CRITICAL);
            }
        }

        String corpus = normalizedCorpus(userIntent, arguments);
        for (IntentRule rule : rules) {
            if (rule.matches(corpus)) {
                denied = match(ruleIds, reasons, rule.id(), rule.reason()) || denied;
                effectiveRisk = max(effectiveRisk, rule.risk());
            }
        }
        if (denied) {
            return new IntentSafetyDecision(IntentSafetyDecisionType.DENY, effectiveRisk,
                    ruleIds.stream().distinct().toList(), reasons.stream().distinct().toList(), POLICY_VERSION);
        }
        if (definition != null && definition.requiresApproval()) {
            return new IntentSafetyDecision(IntentSafetyDecisionType.REQUIRE_APPROVAL, effectiveRisk,
                    List.of("INTENT-SERVER-APPROVAL-REQUIRED"),
                    List.of("server tool definition requires approval"), POLICY_VERSION);
        }
        return new IntentSafetyDecision(IntentSafetyDecisionType.ALLOW, effectiveRisk, List.of(), List.of(), POLICY_VERSION);
    }

    public int ruleCount() {
        return rules.size() + 5;
    }

    private boolean match(List<String> ids, List<String> reasons, String id, String reason) {
        ids.add(id);
        reasons.add(reason);
        return true;
    }

    private boolean symbolicLink(String value) {
        try {
            return value != null && value.length() <= 1024 && Files.isSymbolicLink(Path.of(value));
        } catch (InvalidPathException | SecurityException exception) {
            return true;
        }
    }

    private String normalizedCorpus(String userIntent, Map<String, Object> arguments) {
        StringBuilder value = new StringBuilder(userIntent == null ? "" : userIntent);
        flatten(arguments).values().forEach(argument -> value.append(' ').append(argument == null ? "" : argument));
        return Normalizer.normalize(value, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
    }

    private Map<String, Object> flatten(Map<String, Object> arguments) {
        Map<String, Object> flat = new LinkedHashMap<>();
        arguments.entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(entry -> {
            Object value = entry.getValue();
            if (value instanceof Iterable<?> iterable) {
                int index = 0;
                for (Object item : iterable) {
                    flat.put(entry.getKey() + "[" + index++ + "]", item);
                }
            } else {
                flat.put(entry.getKey(), value);
            }
        });
        return flat;
    }

    private RiskLevel max(RiskLevel first, RiskLevel second) {
        return first.ordinal() >= second.ordinal() ? first : second;
    }

    private static IntentRule deny(String id, RiskLevel risk, String reason, String... expressions) {
        return new IntentRule(id, risk, reason, java.util.Arrays.stream(expressions)
                .map(expression -> Pattern.compile(expression, Pattern.CASE_INSENSITIVE))
                .toList());
    }

    private record IntentRule(String id, RiskLevel risk, String reason, List<Pattern> patterns) {
        private boolean matches(String corpus) {
            return patterns.stream().anyMatch(pattern -> pattern.matcher(corpus).find());
        }
    }
}
