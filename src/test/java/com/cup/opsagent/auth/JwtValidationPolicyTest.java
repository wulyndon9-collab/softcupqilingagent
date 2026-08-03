package com.cup.opsagent.auth;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JwtValidationPolicyTest {

    private static final String ISSUER = "https://idp.example.test";

    @Test
    void rejectsWrongIssuerAudienceExpirationAndNotBefore() {
        SafeOpsAuthProperties properties = new SafeOpsAuthProperties();
        properties.setAudiences(Set.of("safeops-api"));
        properties.setClockSkew(Duration.ZERO);
        Instant now = Instant.now();

        assertThat(validate(jwt(ISSUER, List.of("safeops-api"), now.minusSeconds(1), now.plusSeconds(30)), properties)).isFalse();
        assertThat(validate(jwt("https://evil.example.test", List.of("safeops-api"), now.minusSeconds(1), now.plusSeconds(30)), properties)).isTrue();
        assertThat(validate(jwt(ISSUER, List.of("other-api"), now.minusSeconds(1), now.plusSeconds(30)), properties)).isTrue();
        assertThat(validate(jwt(ISSUER, List.of("safeops-api"), now.minusSeconds(60), now.minusSeconds(1)), properties)).isTrue();
        assertThat(validate(jwt(ISSUER, List.of("safeops-api"), now.plusSeconds(30), now.plusSeconds(60)), properties)).isTrue();
    }

    @Test
    void rejectsTokenSignedByUntrustedKey() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        KeyPair trusted = generator.generateKeyPair();
        KeyPair attacker = generator.generateKeyPair();
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withPublicKey((RSAPublicKey) trusted.getPublic()).build();

        SignedJWT token = new SignedJWT(
                new JWSHeader(JWSAlgorithm.RS256),
                new JWTClaimsSet.Builder()
                        .subject("actor-1")
                        .issuer(ISSUER)
                        .audience("safeops-api")
                        .expirationTime(Date.from(Instant.now().plusSeconds(60)))
                        .build()
        );
        token.sign(new RSASSASigner((RSAPrivateKey) attacker.getPrivate()));

        assertThatThrownBy(() -> decoder.decode(token.serialize())).isInstanceOf(JwtException.class);
    }

    private boolean validate(Jwt token, SafeOpsAuthProperties properties) {
        return JwtSecurityConfiguration.jwtValidator(ISSUER, properties).validate(token).hasErrors();
    }

    private Jwt jwt(String issuer, List<String> audience, Instant notBefore, Instant expiresAt) {
        return Jwt.withTokenValue("test-token")
                .header("alg", "RS256")
                .subject("actor-1")
                .issuer(issuer)
                .audience(audience)
                .notBefore(notBefore)
                .issuedAt(notBefore)
                .expiresAt(expiresAt)
                .build();
    }
}
