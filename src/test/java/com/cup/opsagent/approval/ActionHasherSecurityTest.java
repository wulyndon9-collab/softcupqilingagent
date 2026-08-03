package com.cup.opsagent.approval;

import com.cup.opsagent.tool.core.RiskLevel;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ActionHasherSecurityTest {

    @Test
    void canonicalHashIsIndependentOfMapInsertionOrder() {
        Map<String, Object> first = new LinkedHashMap<>();
        first.put("serviceName", "nginx");
        first.put("replicas", 2.0);
        Map<String, Object> second = new LinkedHashMap<>();
        second.put("replicas", 2);
        second.put("serviceName", "nginx");

        assertThat(ActionHasher.hash("restart_service", first, RiskLevel.MEDIUM))
                .isEqualTo(ActionHasher.hash("restart_service", second, RiskLevel.MEDIUM));
    }

    @Test
    void rejectsDeepWideAndOversizedCanonicalInputBeforeResourceExhaustion() {
        Object deep = "leaf";
        for (int index = 0; index < 20; index++) {
            deep = List.of(deep);
        }
        Object finalDeep = deep;
        assertThatThrownBy(() -> ActionHasher.hash(
                "restart_service", Map.of("nested", finalDeep), RiskLevel.MEDIUM))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("nesting depth");

        List<Integer> wide = new ArrayList<>();
        for (int index = 0; index < 129; index++) {
            wide.add(index);
        }
        assertThatThrownBy(() -> ActionHasher.hash(
                "restart_service", Map.of("wide", wide), RiskLevel.MEDIUM))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("maximum size");

        assertThatThrownBy(() -> ActionHasher.hash(
                "restart_service", Map.of("value", "x".repeat(16_385)), RiskLevel.MEDIUM))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("string");
    }
}
