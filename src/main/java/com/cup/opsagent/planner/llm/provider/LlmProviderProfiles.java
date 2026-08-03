package com.cup.opsagent.planner.llm.provider;

import java.util.Locale;
import java.util.Map;

/**
 * Explicit protocol and capability profiles for providers used by the planner.
 * "OpenAI compatible" describes a message envelope, not identical parameter
 * semantics, so optional request fields are emitted only by a known profile.
 */
public final class LlmProviderProfiles {

    private LlmProviderProfiles() {
    }

    public static Profile resolve(String provider) {
        String name = provider == null ? "" : provider.trim().toLowerCase(Locale.ROOT);
        return switch (name) {
            case "bigmodel", "glm", "zhipu" -> Profile.GLM;
            case "deepseek" -> Profile.DEEPSEEK;
            case "qwen", "dashscope" -> Profile.QWEN;
            case "minimax" -> Profile.MINIMAX;
            case "openai" -> Profile.OPENAI;
            case "openai-compatible" -> Profile.GENERIC_OPENAI_COMPATIBLE;
            default -> throw misconfigured("unsupported SAFEOPS_LLM_PROVIDER: " + provider
                    + "; use openai, bigmodel, deepseek, qwen, minimax, or openai-compatible");
        };
    }

    public static boolean isSupported(String provider) {
        try {
            resolve(provider);
            return true;
        } catch (LlmProviderException ignored) {
            return false;
        }
    }

    private static LlmProviderException misconfigured(String message) {
        return new LlmProviderException(LlmProviderErrorCode.LLM_PROVIDER_MISCONFIGURED, message);
    }

    public enum Profile {
        /** Zhipu GLM: max_tokens, response_format and thinking are documented. */
        GLM(true, true, ThinkingStyle.TYPE, true),
        /** DeepSeek thinking turns must not send temperature/top_p. */
        DEEPSEEK(true, true, ThinkingStyle.TYPE, false),
        /** DashScope OpenAI endpoint uses a top-level enable_thinking flag. */
        QWEN(true, true, ThinkingStyle.ENABLE_THINKING, true),
        /** Keep optional JSON mode disabled until the chosen MiniMax endpoint is verified. */
        MINIMAX(false, true, ThinkingStyle.ADAPTIVE_OR_DISABLED, true),
        OPENAI(true, true, ThinkingStyle.NONE, true),
        /** A wire-compatible endpoint gets only required fields by default. */
        GENERIC_OPENAI_COMPATIBLE(false, false, ThinkingStyle.NONE, false);

        private final boolean jsonObject;
        private final boolean temperature;
        private final ThinkingStyle thinkingStyle;
        private final boolean deterministicSampling;

        Profile(boolean jsonObject, boolean temperature, ThinkingStyle thinkingStyle, boolean deterministicSampling) {
            this.jsonObject = jsonObject;
            this.temperature = temperature;
            this.thinkingStyle = thinkingStyle;
            this.deterministicSampling = deterministicSampling;
        }

        public void validate(LlmProviderProperties properties) {
            if (properties.isResponseFormatJsonObject() && !jsonObject) {
                throw misconfigured("provider " + properties.getProvider()
                        + " has no verified JSON-object response profile; set SAFEOPS_LLM_RESPONSE_FORMAT_JSON_OBJECT=false");
            }
            if ("enabled".equals(properties.normalizedThinkingMode()) && thinkingStyle == ThinkingStyle.NONE) {
                throw misconfigured("provider " + properties.getProvider() + " has no verified thinking parameter profile");
            }
            if (!temperature && Double.compare(properties.getTemperature(), 0.0d) != 0) {
                throw misconfigured("provider " + properties.getProvider()
                        + " does not have a verified temperature profile; use temperature=0");
            }
        }

        public boolean sendTemperature(LlmProviderProperties properties) {
            if (!temperature || isDeterministic(properties)) {
                return false;
            }
            return !(this == DEEPSEEK && "enabled".equals(properties.normalizedThinkingMode()));
        }

        public Map<String, Object> customParameters(LlmProviderProperties properties) {
            String thinking = properties.normalizedThinkingMode();
            if (this == GLM && isDeterministic(properties)) {
                if (thinking.isEmpty()) {
                    return Map.of("do_sample", false);
                }
                return Map.of("do_sample", false, "thinking", Map.of("type", thinking));
            }
            if (thinking.isEmpty()) {
                return Map.of();
            }
            return switch (thinkingStyle) {
                case TYPE -> Map.of("thinking", Map.of("type", thinking));
                case ENABLE_THINKING -> Map.of("enable_thinking", "enabled".equals(thinking));
                case ADAPTIVE_OR_DISABLED -> Map.of("thinking", Map.of("type", "enabled".equals(thinking) ? "adaptive" : "disabled"));
                case NONE -> Map.of();
            };
        }

        private boolean isDeterministic(LlmProviderProperties properties) {
            return deterministicSampling && Double.compare(properties.getTemperature(), 0.0d) == 0;
        }
    }

    private enum ThinkingStyle { TYPE, ENABLE_THINKING, ADAPTIVE_OR_DISABLED, NONE }
}
