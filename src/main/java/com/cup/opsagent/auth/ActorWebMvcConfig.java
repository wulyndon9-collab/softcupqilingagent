package com.cup.opsagent.auth;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import com.cup.opsagent.ratelimit.ApiRateLimitInterceptor;

import java.util.List;

@Configuration
public class ActorWebMvcConfig implements WebMvcConfigurer {

    private final ActorMethodArgumentResolver actorMethodArgumentResolver;
    private final ApiRateLimitInterceptor rateLimitInterceptor;

    public ActorWebMvcConfig(
            ActorMethodArgumentResolver actorMethodArgumentResolver,
            ApiRateLimitInterceptor rateLimitInterceptor
    ) {
        this.actorMethodArgumentResolver = actorMethodArgumentResolver;
        this.rateLimitInterceptor = rateLimitInterceptor;
    }

    @Override
    public void addArgumentResolvers(List<HandlerMethodArgumentResolver> resolvers) {
        resolvers.add(actorMethodArgumentResolver);
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(rateLimitInterceptor).addPathPatterns("/api/**");
    }
}
