package com.cup.opsagent.auth;

import com.cup.opsagent.api.ApiErrorResponse;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import com.cup.opsagent.observability.OpsMetrics;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

@Component
public class JsonSecurityErrorWriter {

    private final ObjectMapper objectMapper;
    private final OpsMetrics metrics;

    public JsonSecurityErrorWriter(ObjectMapper objectMapper, OpsMetrics metrics) {
        this.objectMapper = objectMapper;
        this.metrics = metrics;
    }

    public void unauthenticated(HttpServletRequest request, HttpServletResponse response, Exception ignored) throws IOException {
        metrics.authentication("unauthenticated");
        write(request, response, HttpServletResponse.SC_UNAUTHORIZED, "UNAUTHENTICATED", "authentication is required");
    }

    public void accessDenied(HttpServletRequest request, HttpServletResponse response, Exception ignored) throws IOException {
        metrics.authentication("access_denied");
        write(request, response, HttpServletResponse.SC_FORBIDDEN, "ACCESS_DENIED", "access is denied");
    }

    private void write(HttpServletRequest request, HttpServletResponse response, int status, String code, String message) throws IOException {
        response.setStatus(status);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        objectMapper.writeValue(response.getOutputStream(), ApiErrorResponse.of(code, message, status, request));
    }
}
