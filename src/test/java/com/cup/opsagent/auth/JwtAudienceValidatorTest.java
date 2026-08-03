package com.cup.opsagent.auth;

import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;

import java.time.Instant;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class JwtAudienceValidatorTest {

    private final JwtAudienceValidator validator = new JwtAudienceValidator(Set.of("safeops-api"));

    @Test
    void acceptsConfiguredAudience() {
        assertThat(validator.validate(jwt(List.of("other", "safeops-api"))).hasErrors()).isFalse();
    }

    @Test
    void rejectsMissingOrWrongAudience() {
        assertThat(validator.validate(jwt(List.of("wrong-api"))).hasErrors()).isTrue();
        assertThat(validator.validate(jwt(List.of())).hasErrors()).isTrue();
    }

    private Jwt jwt(List<String> audience) {
        Instant now = Instant.parse("2026-07-14T05:00:00Z");
        return Jwt.withTokenValue("test-token")
                .header("alg", "none")
                .subject("actor-1")
                .audience(audience)
                .issuedAt(now)
                .expiresAt(now.plusSeconds(60))
                .build();
    }
}
