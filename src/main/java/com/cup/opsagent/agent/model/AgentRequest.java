package com.cup.opsagent.agent.model;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record AgentRequest(
        @NotBlank(message = "message must not be blank")
        @Size(max = 20000, message = "message must not exceed 20000 characters")
        String message,
        @Size(max = 128)
        @Pattern(regexp = "^[A-Za-z0-9][A-Za-z0-9._:-]{0,127}$")
        String sessionId,
        @Size(max = 128)
        String userId
) {
}
