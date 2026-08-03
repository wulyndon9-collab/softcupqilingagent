package com.cup.opsagent.safety;

import com.cup.opsagent.safety.intent.IntentSafetyDecision;
import com.cup.opsagent.safety.validation.SchemaValidationResult;
import com.cup.opsagent.safety.validation.ToolArgumentValidationResult;

public record SafetyEvaluation(
        SchemaValidationResult schemaValidation,
        IntentSafetyDecision intentDecision,
        ToolArgumentValidationResult argumentValidation,
        PolicyDecision policyDecision
) {
}
