package com.cup.opsagent.auth;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.MethodParameter;
import org.springframework.core.env.Environment;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;

@Component
public class ActorMethodArgumentResolver implements HandlerMethodArgumentResolver {

    private final ActorResolver actorResolver;
    private final Environment environment;

    @Autowired
    public ActorMethodArgumentResolver(ActorResolver actorResolver, Environment environment) {
        this.actorResolver = actorResolver;
        this.environment = environment;
    }

    ActorMethodArgumentResolver(ActorResolver actorResolver) {
        this(actorResolver, null);
    }

    @Override
    public boolean supportsParameter(MethodParameter parameter) {
        return parameter.hasParameterAnnotation(CurrentActor.class) && Actor.class.isAssignableFrom(parameter.getParameterType());
    }

    @Override
    public Object resolveArgument(
            MethodParameter parameter,
            ModelAndViewContainer mavContainer,
            NativeWebRequest webRequest,
            WebDataBinderFactory binderFactory
    ) {
        if (jwtAuthenticationEnabled()) {
            return resolveFromVerifiedJwt();
        }
        HttpServletRequest request = webRequest.getNativeRequest(HttpServletRequest.class);
        if (request == null) {
            throw new IllegalStateException("HttpServletRequest is required to resolve current actor");
        }
        String actorIdHeader = request.getHeader(ActorResolver.ACTOR_ID_HEADER);
        return actorResolver.resolveFromHeaders(
                actorIdHeader == null ? "demo-anonymous" : actorIdHeader,
                request.getHeader(ActorResolver.ACTOR_TYPE_HEADER),
                request.getHeader(ActorResolver.ACTOR_ROLES_HEADER),
                request.getHeader(ActorResolver.ACTOR_PERMISSIONS_HEADER)
        );
    }

    private Actor resolveFromVerifiedJwt() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (!(authentication instanceof JwtAuthenticationToken jwtAuthentication) || !authentication.isAuthenticated()) {
            throw new SecurityException("verified JWT authentication is required");
        }
        return actorResolver.resolveFromClaims(jwtAuthentication.getToken().getClaims());
    }

    private boolean jwtAuthenticationEnabled() {
        return environment != null && environment.matchesProfiles("jwt-auth");
    }
}
