package com.dmc.lplates.config;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.lang.NonNull;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Authenticates the trusted web client on /internal/** with a shared secret (X-Service-Token).
 * These endpoints carry payment state that no end user may set, and Stripe webhooks arrive
 * without any user session. With no token configured the endpoints are unreachable.
 */
@Component
public class ServiceTokenFilter extends OncePerRequestFilter {

    public static final String HEADER = "X-Service-Token";
    private static final int MINIMUM_LENGTH = 32;

    private final byte[] expected;

    public ServiceTokenFilter(@Value("${app.service.token:}") String token) {
        String configured = token == null ? "" : token.trim();
        if (!configured.isEmpty() && configured.length() < MINIMUM_LENGTH) {
            throw new IllegalStateException("app.service.token must be at least " + MINIMUM_LENGTH + " characters");
        }
        this.expected = configured.isEmpty() ? null : configured.getBytes(StandardCharsets.UTF_8);
    }

    @Override
    protected void doFilterInternal(@NonNull HttpServletRequest request,
                                    @NonNull HttpServletResponse response,
                                    @NonNull FilterChain filterChain) throws ServletException, IOException {
        String presented = request.getHeader(HEADER);
        if (expected != null && presented != null
                && request.getRequestURI().startsWith(request.getContextPath() + "/internal/")
                && MessageDigest.isEqual(expected, presented.getBytes(StandardCharsets.UTF_8))) {
            SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                    "lplates-web", null, List.of(new SimpleGrantedAuthority("ROLE_SERVICE"))));
        }
        filterChain.doFilter(request, response);
    }
}
