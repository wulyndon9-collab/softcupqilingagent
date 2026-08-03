package com.cup.opsagent.ratelimit;

import com.cup.opsagent.auth.Actor;
import com.cup.opsagent.auth.ActorResolver;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

import java.time.Duration;
import java.time.Instant;

@Component
public class ApiRateLimitInterceptor implements HandlerInterceptor {

    private final ApiRateLimiter rateLimiter;
    private final ActorResolver actorResolver;
    private final boolean enabled;

    public ApiRateLimitInterceptor(
            ApiRateLimiter rateLimiter,
            ActorResolver actorResolver,
            @Value("${ops-agent.rate-limit.enabled:true}") boolean enabled
    ) {
        this.rateLimiter = rateLimiter;
        this.actorResolver = actorResolver;
        this.enabled = enabled;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        PolicyMatch match = policy(request.getMethod(), request.getRequestURI());
        if (!enabled || match == null) {
            return true;
        }
        Actor actor = currentActor(request);
        RateLimitDecision decision = rateLimiter.consume(
                new RateLimitKey(match.name(), actor.actorId(), bounded(request.getRemoteAddr())),
                match.policy(), Instant.now());
        response.setHeader("X-RateLimit-Remaining", Integer.toString(decision.remaining()));
        if (!decision.allowed()) {
            long retryAfter = Math.max(1, decision.retryAfter().toSeconds());
            response.setHeader("Retry-After", Long.toString(retryAfter));
            throw new RateLimitExceededException(retryAfter);
        }
        return true;
    }

    private Actor currentActor(HttpServletRequest request) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication instanceof JwtAuthenticationToken jwt && authentication.isAuthenticated()) {
            return actorResolver.resolveFromClaims(jwt.getToken().getClaims());
        }
        String actorId = request.getHeader(ActorResolver.ACTOR_ID_HEADER);
        return actorResolver.resolveFromHeaders(
                actorId == null || actorId.isBlank() ? "demo-anonymous" : actorId,
                request.getHeader(ActorResolver.ACTOR_TYPE_HEADER),
                request.getHeader(ActorResolver.ACTOR_ROLES_HEADER),
                request.getHeader(ActorResolver.ACTOR_PERMISSIONS_HEADER));
    }

    private PolicyMatch policy(String method, String path) {
        if ("POST".equals(method) && "/api/agent/chat".equals(path)) {
            return new PolicyMatch("agent-chat", new RateLimitPolicy(20, Duration.ofMinutes(1)));
        }
        if ("POST".equals(method) && "/api/rag/knowledge/ingest".equals(path)) {
            return new PolicyMatch("rag-ingest", new RateLimitPolicy(10, Duration.ofMinutes(1)));
        }
        if ("GET".equals(method) && "/api/rag/knowledge/search".equals(path)) {
            return new PolicyMatch("rag-search", new RateLimitPolicy(60, Duration.ofMinutes(1)));
        }
        if ("POST".equals(method) && "/api/approvals/execute".equals(path)) {
            return new PolicyMatch("execution-submit", new RateLimitPolicy(20, Duration.ofMinutes(1)));
        }
        if ("POST".equals(method) && path.startsWith("/api/executions/")
                && (path.endsWith("/cancel") || path.endsWith("/recover"))) {
            return new PolicyMatch("execution-control", new RateLimitPolicy(30, Duration.ofMinutes(1)));
        }
        return null;
    }

    private String bounded(String value) {
        if (value == null || value.isBlank()) {
            return "unknown";
        }
        return value.length() <= 64 ? value : value.substring(0, 64);
    }

    private record PolicyMatch(String name, RateLimitPolicy policy) {
    }
}
