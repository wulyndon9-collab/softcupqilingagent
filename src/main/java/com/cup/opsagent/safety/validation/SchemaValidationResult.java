package com.cup.opsagent.safety.validation;

import java.util.List;

public record SchemaValidationResult(boolean valid, List<String> ruleIds, List<String> reasons) {
    public SchemaValidationResult {
        ruleIds = ruleIds == null ? List.of() : List.copyOf(ruleIds);
        reasons = reasons == null ? List.of() : List.copyOf(reasons);
    }

    public static SchemaValidationResult allowed() {
        return new SchemaValidationResult(true, List.of(), List.of());
    }

    public static SchemaValidationResult invalid(String ruleId, String reason) {
        return new SchemaValidationResult(false, List.of(ruleId), List.of(reason));
    }
}
