package com.cup.opsagent.mcp;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import org.springframework.stereotype.Component;
import org.springframework.context.annotation.Profile;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

@Component
@Profile("mcp-http")
public class McpSessionRequestFilter extends OncePerRequestFilter {

    public static final String VERIFIED_IDENTITY_ATTRIBUTE = McpSessionRequestFilter.class.getName() + ".identity";
    public static final String SESSION_HEADER = "Mcp-Session-Id";

    private final McpProperties properties;
    private final McpIdentityResolver identityResolver;
    private final McpSessionRegistry sessions;

    public McpSessionRequestFilter(
            McpProperties properties,
            McpIdentityResolver identityResolver,
            McpSessionRegistry sessions
    ) {
        this.properties = properties;
        this.identityResolver = identityResolver;
        this.sessions = sessions;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        return !path.equals(properties.getEndpoint()) && !path.startsWith(properties.getEndpoint() + "/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        long contentLength = request.getContentLengthLong();
        if (contentLength > properties.getMaxRequestBytes()) {
            writeError(response, HttpServletResponse.SC_REQUEST_ENTITY_TOO_LARGE, "MCP_REQUEST_TOO_LARGE");
            return;
        }
        try {
            HttpServletRequest boundedRequest = boundedRequest(request);
            if (boundedRequest == null) {
                writeError(response, HttpServletResponse.SC_REQUEST_ENTITY_TOO_LARGE, "MCP_REQUEST_TOO_LARGE");
                return;
            }
            McpIdentity identity = identityResolver.resolve(boundedRequest);
            boundedRequest.setAttribute(VERIFIED_IDENTITY_ATTRIBUTE, identity);
            String sessionId = boundedRequest.getHeader(SESSION_HEADER);
            if (sessionId != null && !sessionId.isBlank()) {
                sessions.bindOrValidate(sessionId, identity);
            }
            chain.doFilter(boundedRequest, response);
        } catch (McpAccessDeniedException exception) {
            writeError(response, HttpServletResponse.SC_FORBIDDEN, "MCP_ACCESS_DENIED");
        }
    }

    private HttpServletRequest boundedRequest(HttpServletRequest request) throws IOException {
        if (!"POST".equalsIgnoreCase(request.getMethod())) {
            return request;
        }
        int limit = properties.getMaxRequestBytes();
        byte[] body = request.getInputStream().readNBytes(limit + 1);
        if (body.length > limit) {
            return null;
        }
        return new CachedBodyRequest(request, body);
    }

    private void writeError(HttpServletResponse response, int status, String code) throws IOException {
        if (response.isCommitted()) {
            return;
        }
        response.resetBuffer();
        response.setStatus(status);
        response.setContentType("application/json");
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write("{\"error\":\"" + code + "\"}");
        response.flushBuffer();
    }

    private static final class CachedBodyRequest extends HttpServletRequestWrapper {
        private final byte[] body;

        private CachedBodyRequest(HttpServletRequest request, byte[] body) {
            super(request);
            this.body = body.clone();
        }

        @Override
        public ServletInputStream getInputStream() {
            ByteArrayInputStream input = new ByteArrayInputStream(body);
            return new ServletInputStream() {
                @Override
                public boolean isFinished() {
                    return input.available() == 0;
                }

                @Override
                public boolean isReady() {
                    return true;
                }

                @Override
                public void setReadListener(ReadListener readListener) {
                    if (readListener == null) {
                        throw new IllegalArgumentException("readListener must not be null");
                    }
                    try {
                        if (isFinished()) {
                            readListener.onAllDataRead();
                        } else {
                            readListener.onDataAvailable();
                        }
                    } catch (IOException exception) {
                        readListener.onError(exception);
                    }
                }

                @Override
                public int read() {
                    return input.read();
                }

                @Override
                public int read(byte[] target, int offset, int length) {
                    return input.read(target, offset, length);
                }
            };
        }

        @Override
        public BufferedReader getReader() {
            return new BufferedReader(new InputStreamReader(getInputStream(), StandardCharsets.UTF_8));
        }

        @Override
        public int getContentLength() {
            return body.length;
        }

        @Override
        public long getContentLengthLong() {
            return body.length;
        }
    }
}
