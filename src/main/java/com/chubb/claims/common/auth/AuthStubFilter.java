package com.chubb.claims.common.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Stubs auth via X-User-Id / X-Role headers (real OIDC/JWT is out of scope). Only wired
 * for /api/* (see WebFilterConfig) so actuator/Swagger stay open. Writes a ProblemDetail
 * body directly on failure rather than throwing, because exceptions thrown from a Filter
 * run before DispatcherServlet and are never seen by GlobalExceptionHandler.
 */
public class AuthStubFilter extends OncePerRequestFilter {

    private final ObjectMapper objectMapper;

    public AuthStubFilter(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        UUID userId;
        Role role;
        try {
            userId = UUID.fromString(request.getHeader("X-User-Id"));
            role = Role.valueOf(request.getHeader("X-Role"));
        } catch (IllegalArgumentException | NullPointerException e) {
            writeUnauthorized(response);
            return;
        }

        try {
            ActorContext.set(new Actor(userId, role));
            filterChain.doFilter(request, response);
        } finally {
            ActorContext.clear();
        }
    }

    private void writeUnauthorized(HttpServletResponse response) throws IOException {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.UNAUTHORIZED,
                "X-User-Id (a UUID) and X-Role (CLAIMANT, HANDLER, or MANAGER) headers are required.");
        problem.setProperty("code", "MISSING_AUTH_HEADERS");
        response.setStatus(HttpStatus.UNAUTHORIZED.value());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        objectMapper.writeValue(response.getOutputStream(), problem);
    }
}
