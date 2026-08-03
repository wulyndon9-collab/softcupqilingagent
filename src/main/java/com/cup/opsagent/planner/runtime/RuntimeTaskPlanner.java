package com.cup.opsagent.planner.runtime;

import com.cup.opsagent.agent.model.TaskPlan;
import com.cup.opsagent.planner.TaskPlanner;
import com.cup.opsagent.planner.TraceAwareTaskPlanner;
import com.cup.opsagent.planner.llm.PlannerMode;
import com.cup.opsagent.planner.llm.provider.LlmProviderException;
import com.cup.opsagent.planner.llm.provider.LlmProviderProperties;
import com.cup.opsagent.planner.llm.provider.LlmProviderProfiles;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Atomically routes each planning request through one immutable planner binding.
 * An in-flight request keeps its captured generation while later requests observe
 * a successfully activated generation.
 */
public class RuntimeTaskPlanner implements TraceAwareTaskPlanner {

    private static final String REAL_MODE_PREFLIGHT_PROMPT =
            "Perform a read-only application health diagnosis and return a valid tool plan.";

    private final TaskPlanner demoPlanner;
    private final TaskPlanner realPlanner;
    private final LlmProviderProperties realProperties;
    private final PlannerMode demoMode;
    private final String demoProvider;
    private final String demoModel;
    private final boolean switchAllowed;
    private final AtomicReference<Binding> active;

    public RuntimeTaskPlanner(
            TaskPlanner demoPlanner,
            TaskPlanner realPlanner,
            LlmProviderProperties realProperties,
            PlannerMode startupMode,
            String demoProvider,
            String demoModel,
            boolean switchAllowed
    ) {
        this.demoPlanner = requirePlanner(demoPlanner, "demoPlanner");
        this.realPlanner = requirePlanner(realPlanner, "realPlanner");
        this.realProperties = realProperties == null ? new LlmProviderProperties() : realProperties;
        this.switchAllowed = switchAllowed;
        PlannerMode effectiveStartupMode = startupMode == null ? PlannerMode.RULE : startupMode;
        this.demoMode = effectiveStartupMode == PlannerMode.FAKE_LLM ? PlannerMode.FAKE_LLM : PlannerMode.RULE;
        this.demoProvider = safe(demoProvider);
        this.demoModel = safe(demoModel);
        boolean realStartup = effectiveStartupMode == PlannerMode.LLM;
        Instant startupTime = Instant.now();
        PlannerDescriptor descriptor;
        if (realStartup) {
            assertRealModeReady();
            // Fail closed at startup: do not advertise REAL_LLM until the provider
            // has returned one valid planning-only response.
            realPlanner.plan(REAL_MODE_PREFLIGHT_PROMPT);
            descriptor = realDescriptor(1, "startup", startupTime);
        } else {
            descriptor = demoDescriptor(1, "startup", startupTime);
        }
        this.active = new AtomicReference<>(new Binding(
                descriptor,
                realStartup ? this.realPlanner : this.demoPlanner
        ));
    }

    public PlannerInvocation captureInvocation() {
        Binding binding = active.get();
        return new PlannerInvocation(binding.descriptor(), binding.delegate());
    }

    @Override
    public TaskPlan plan(String userInput) {
        PlannerInvocation invocation = captureInvocation();
        return invocation.delegate().plan(userInput);
    }

    @Override
    public TaskPlan plan(String traceId, String userInput) {
        return captureInvocation().plan(traceId, userInput);
    }

    public synchronized PlannerModeSwitchResult switchMode(PlannerRuntimeMode targetMode, String actorId) {
        if (!switchAllowed) {
            throw new IllegalStateException("runtime planner switching is disabled for this deployment");
        }
        if (targetMode == null) {
            throw new IllegalArgumentException("target planner mode is required");
        }
        Binding previous = active.get();
        if (previous.descriptor().mode() == targetMode) {
            return new PlannerModeSwitchResult(previous.descriptor(), status(), false);
        }

        long nextGeneration = previous.descriptor().generation() + 1;
        Instant changedAt = Instant.now();
        String changedBy = actorId == null || actorId.isBlank() ? "unknown" : actorId.trim();
        Binding next;
        if (targetMode == PlannerRuntimeMode.REAL_LLM) {
            assertRealModeReady();
            // Planning only: no tool execution is possible during the preflight.
            realPlanner.plan(REAL_MODE_PREFLIGHT_PROMPT);
            next = new Binding(realDescriptor(nextGeneration, changedBy, changedAt), realPlanner);
        } else {
            next = new Binding(demoDescriptor(nextGeneration, changedBy, changedAt), demoPlanner);
        }
        if (!active.compareAndSet(previous, next)) {
            throw new IllegalStateException("planner runtime binding changed concurrently");
        }
        return new PlannerModeSwitchResult(previous.descriptor(), status(), true);
    }

    public PlannerRuntimeStatus status() {
        Binding binding = active.get();
        String unavailableReason = realModeUnavailableReason();
        boolean ready = unavailableReason.isBlank();
        return new PlannerRuntimeStatus(
                binding.descriptor().mode(),
                binding.descriptor().planner(),
                binding.descriptor().provider(),
                binding.descriptor().model(),
                binding.descriptor().generation(),
                binding.descriptor().activatedAt(),
                binding.descriptor().activatedBy(),
                switchAllowed,
                List.of(PlannerRuntimeMode.DEMO, PlannerRuntimeMode.REAL_LLM),
                ready,
                safe(realProperties.getProvider()),
                safe(realProperties.getModel()),
                realProperties.safeBaseUrlHost(),
                !safe(realProperties.getApiKey()).isBlank(),
                unavailableReason
        );
    }

    private PlannerDescriptor realDescriptor(long generation, String actorId, Instant activatedAt) {
        return new PlannerDescriptor(
                PlannerRuntimeMode.REAL_LLM,
                "LLM",
                safe(realProperties.getProvider()),
                safe(realProperties.getModel()),
                generation,
                activatedAt,
                actorId
        );
    }

    private PlannerDescriptor demoDescriptor(long generation, String actorId, Instant activatedAt) {
        return new PlannerDescriptor(
                PlannerRuntimeMode.DEMO,
                demoMode.name(),
                demoProvider,
                demoModel,
                generation,
                activatedAt,
                actorId
        );
    }

    private void assertRealModeReady() {
        String unavailableReason = realModeUnavailableReason();
        if (!unavailableReason.isBlank()) {
            throw new IllegalStateException("real LLM mode is not ready: " + unavailableReason);
        }
    }

    private String realModeUnavailableReason() {
        if (!LlmProviderProfiles.isSupported(realProperties.getProvider())) {
            return "SAFEOPS_LLM_PROVIDER is not a supported provider profile";
        }
        try {
            realProperties.validateForLlmMode();
            return "";
        } catch (LlmProviderException exception) {
            return exception.getMessage() == null ? "LLM configuration is invalid" : exception.getMessage();
        }
    }

    private static TaskPlanner requirePlanner(TaskPlanner planner, String name) {
        if (planner == null) {
            throw new IllegalArgumentException(name + " must not be null");
        }
        return planner;
    }

    private static String safe(String value) {
        return value == null ? "" : value;
    }

    private record Binding(PlannerDescriptor descriptor, TaskPlanner delegate) {
    }
}
