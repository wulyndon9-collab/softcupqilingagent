package com.cup.opsagent.auth;

import com.cup.opsagent.mcp.McpProperties;
import com.cup.opsagent.mcp.McpSessionRequestFilter;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;
import org.springframework.context.annotation.Profile;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtDecoders;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter;

import java.net.URI;

@Configuration
@Profile("jwt-auth")
public class JwtSecurityConfiguration {

    @Bean
    SecurityFilterChain jwtSecurityFilterChain(
            HttpSecurity http,
            JsonSecurityErrorWriter securityErrors,
            Environment environment,
            McpProperties mcpProperties,
            ObjectProvider<McpSessionRequestFilter> mcpSessionRequestFilter
    ) throws Exception {
        http
                .csrf(csrf -> csrf.disable())
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(authorize -> authorize
                        .requestMatchers("/actuator/health", "/actuator/health/**", "/actuator/info", "/error").permitAll()
                        .requestMatchers("/actuator/prometheus").hasAuthority("SCOPE_metrics.read")
                        .requestMatchers(HttpMethod.OPTIONS, "/**").permitAll()
                        .requestMatchers("/api/**").authenticated()
                        .requestMatchers(mcpProperties.getEndpoint(), mcpProperties.getEndpoint() + "/**").authenticated()
                        .anyRequest().denyAll())
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint(securityErrors::unauthenticated)
                        .accessDeniedHandler(securityErrors::accessDenied))
                .oauth2ResourceServer(resourceServer -> resourceServer
                        .authenticationEntryPoint(securityErrors::unauthenticated)
                        .accessDeniedHandler(securityErrors::accessDenied)
                        .jwt(jwt -> { }))
                .headers(headers -> headers
                        .contentTypeOptions(contentType -> { })
                        .frameOptions(frame -> frame.deny())
                        .referrerPolicy(referrer -> referrer.policy(ReferrerPolicyHeaderWriter.ReferrerPolicy.NO_REFERRER))
                        .contentSecurityPolicy(csp -> csp.policyDirectives("default-src 'none'; frame-ancestors 'none'; base-uri 'none'")));
        McpSessionRequestFilter mcpFilter = mcpSessionRequestFilter.getIfAvailable();
        if (mcpFilter != null) {
            http.addFilterAfter(mcpFilter, BearerTokenAuthenticationFilter.class);
        }
        if (environment.matchesProfiles("prod")) {
            http.headers(headers -> headers.httpStrictTransportSecurity(hsts -> hsts
                    .includeSubDomains(true)
                    .preload(true)
                    .maxAgeInSeconds(31536000)));
        } else {
            http.headers(headers -> headers.httpStrictTransportSecurity(hsts -> hsts.disable()));
        }
        return http.build();
    }

    @Bean
    @Lazy
    @ConditionalOnMissingBean(JwtDecoder.class)
    JwtDecoder jwtDecoder(
            SafeOpsAuthProperties properties,
            Environment environment
    ) {
        String issuer = environment.getProperty("spring.security.oauth2.resourceserver.jwt.issuer-uri", "").trim();
        if (issuer.isBlank()) {
            throw new IllegalStateException("jwt-auth requires a non-blank issuer-uri");
        }
        URI issuerUri;
        try {
            issuerUri = URI.create(issuer);
        } catch (IllegalArgumentException exception) {
            throw new IllegalStateException("JWT issuer-uri must be a valid URI", exception);
        }
        boolean localProfile = environment.matchesProfiles("local", "test");
        if ((!"https".equalsIgnoreCase(issuerUri.getScheme()) || issuerUri.getHost() == null) && !localProfile) {
            throw new IllegalStateException("JWT issuer-uri must use HTTPS outside local/test profiles");
        }
        if (properties.getAudiences().isEmpty()) {
            throw new IllegalStateException("jwt-auth requires at least one accepted audience");
        }
        NimbusJwtDecoder decoder = JwtDecoders.fromIssuerLocation(issuer);
        decoder.setJwtValidator(jwtValidator(issuer, properties));
        return decoder;
    }

    static OAuth2TokenValidator<Jwt> jwtValidator(String issuer, SafeOpsAuthProperties properties) {
        JwtTimestampValidator timestamps = new JwtTimestampValidator(properties.getClockSkew());
        return new DelegatingOAuth2TokenValidator<>(
                timestamps,
                new JwtIssuerValidator(issuer),
                new JwtAudienceValidator(properties.getAudiences())
        );
    }
}
