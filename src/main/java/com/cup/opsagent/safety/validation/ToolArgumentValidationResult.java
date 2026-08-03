package com.cup.opsagent.safety.validation;

import java.util.List;

public record ToolArgumentValidationResult(boolean valid, List<String> ruleIds, List<String> reasons) {
    public ToolArgumentValidationResult {
        ruleIds = ruleIds == null ? List.of() : List.copyOf(ruleIds);
        reasons = reasons == null ? List.of() : List.copyOf(reasons);
    }

    public static ToolArgumentValidationResult allowed() {
        return new ToolArgumentValidationResult(true, List.of(), List.of());
    }

    public static ToolArgumentValidationResult denied(String ruleId, String reason) {
        return new ToolArgumentValidationResult(false, List.of(ruleId), List.of(reason));
    }
}
