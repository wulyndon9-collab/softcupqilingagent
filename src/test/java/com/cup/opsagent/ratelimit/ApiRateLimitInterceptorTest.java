package com.cup.opsagent.ratelimit;

import com.cup.opsagent.auth.ActorResolver;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ApiRateLimitInterceptorTest {

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void highCostEndpointReturnsRetryMetadataAfterActorLimit() {
        ApiRateLimitInterceptor interceptor = new ApiRateLimitInterceptor(
                new InMemoryApiRateLimiter(), new ActorResolver(), true);
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/agent/chat");
        request.addHeader(ActorResolver.ACTOR_ID_HEADER, "operator-1");
        request.setRemoteAddr("192.0.2.10");

        for (int index = 0; index < 20; index++) {
            MockHttpServletResponse response = new MockHttpServletResponse();
            assertThat(interceptor.preHandle(request, response, new Object())).isTrue();
        }
        MockHttpServletResponse denied = new MockHttpServletResponse();
        assertThatThrownBy(() -> interceptor.preHandle(request, denied, new Object()))
                .isInstanceOf(RateLimitExceededException.class);
        assertThat(denied.getHeader("Retry-After")).isNotBlank();
        assertThat(denied.getHeader("X-RateLimit-Remaining")).isEqualTo("0");
    }
}
