package com.cup.opsagent.safety.intent;

import com.cup.opsagent.tool.core.RiskLevel;

import java.util.List;

public record IntentSafetyDecision(
        IntentSafetyDecisionType decision,
        RiskLevel effectiveRisk,
        List<String> matchedRuleIds,
        List<String> reasons,
        String policyVersion
) {
    public IntentSafetyDecision {
        matchedRuleIds = matchedRuleIds == null ? List.of() : List.copyOf(matchedRuleIds);
        reasons = reasons == null ? List.of() : List.copyOf(reasons);
    }
}
