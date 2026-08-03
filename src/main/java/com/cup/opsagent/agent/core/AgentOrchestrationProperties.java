package com.cup.opsagent.agent.core;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Component
@ConfigurationProperties(prefix = "ops-agent.orchestration")
public class AgentOrchestrationProperties {

    public static final int DEFAULT_MAX_ROUNDS = 4;
    public static final int DEFAULT_MAX_STEPS_PER_ROUND = 10;
    public static final int DEFAULT_MAX_TOTAL_STEPS = 20;
    public static final int DEFAULT_MAX_PLANNING_RETRIES_PER_ROUND = 1;
    public static final int DEFAULT_MAX_PROVIDER_RETRIES_PER_ROUND = 2;
    public static final int DEFAULT_PROVIDER_RETRY_BACKOFF_MS = 250;

    private int maxRounds = DEFAULT_MAX_ROUNDS;
    private int maxStepsPerRound = DEFAULT_MAX_STEPS_PER_ROUND;
    private int maxTotalSteps = DEFAULT_MAX_TOTAL_STEPS;
    private int maxPlanningRetriesPerRound = DEFAULT_MAX_PLANNING_RETRIES_PER_ROUND;
    private int maxProviderRetriesPerRound = DEFAULT_MAX_PROVIDER_RETRIES_PER_ROUND;
    private int providerRetryBackoffMs = DEFAULT_PROVIDER_RETRY_BACKOFF_MS;

    public void validate() {
        requireRange(maxRounds, 1, 10, "maxRounds");
        requireRange(maxStepsPerRound, 1, 10, "maxStepsPerRound");
        requireRange(maxTotalSteps, maxStepsPerRound, 50, "maxTotalSteps");
        requireRange(maxPlanningRetriesPerRound, 0, 2, "maxPlanningRetriesPerRound");
        requireRange(maxProviderRetriesPerRound, 0, 3, "maxProviderRetriesPerRound");
        requireRange(providerRetryBackoffMs, 0, 5000, "providerRetryBackoffMs");
    }

    private void requireRange(int value, int minimum, int maximum, String name) {
        if (value < minimum || value > maximum) {
            throw new IllegalArgumentException("orchestration " + name + " must be between " + minimum + " and " + maximum);
        }
    }

    public int getMaxRounds() { return maxRounds; }
    public void setMaxRounds(int maxRounds) { this.maxRounds = maxRounds; }
    public int getMaxStepsPerRound() { return maxStepsPerRound; }
    public void setMaxStepsPerRound(int maxStepsPerRound) { this.maxStepsPerRound = maxStepsPerRound; }
    public int getMaxTotalSteps() { return maxTotalSteps; }
    public void setMaxTotalSteps(int maxTotalSteps) { this.maxTotalSteps = maxTotalSteps; }
    public int getMaxPlanningRetriesPerRound() { return maxPlanningRetriesPerRound; }
    public void setMaxPlanningRetriesPerRound(int maxPlanningRetriesPerRound) { this.maxPlanningRetriesPerRound = maxPlanningRetriesPerRound; }
    public int getMaxProviderRetriesPerRound() { return maxProviderRetriesPerRound; }
    public void setMaxProviderRetriesPerRound(int maxProviderRetriesPerRound) { this.maxProviderRetriesPerRound = maxProviderRetriesPerRound; }
    public int getProviderRetryBackoffMs() { return providerRetryBackoffMs; }
    public void setProviderRetryBackoffMs(int providerRetryBackoffMs) { this.providerRetryBackoffMs = providerRetryBackoffMs; }
}
