package com.payops.identity.adapter.input.security;

import com.payops.identity.application.port.input.ScimTokenAuthenticationUseCase;
import com.payops.shared.application.RateLimiter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;

/**
 * Authenticates {@code /scim/v2/**} with the organisation's SCIM bearer token (looked up by
 * SHA-256 in system scope, before any tenant scope exists) and applies a per-token budget of
 * {@value #REQUESTS_PER_MINUTE} requests a minute. Failures are answered in the SCIM error schema.
 */
@RequiredArgsConstructor
class ScimTokenAuthenticationFilter extends OncePerRequestFilter {

    static final String PATH_PREFIX = "/scim/v2";
    static final int REQUESTS_PER_MINUTE = 300;
    private static final String BEARER = "Bearer ";

    private final ScimTokenAuthenticationUseCase scimTokens;
    private final RateLimiter rateLimiter;

    static boolean isScimPath(HttpServletRequest request) {
        String path = request.getRequestURI();
        return path.equals(PATH_PREFIX) || path.startsWith(PATH_PREFIX + "/");
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !isScimPath(request);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String header = request.getHeader(HttpHeaders.AUTHORIZATION);
        var client = header != null && header.regionMatches(true, 0, BEARER, 0, BEARER.length())
                ? scimTokens.authenticate(header.substring(BEARER.length()).trim()).orElse(null)
                : null;
        if (client == null) {
            response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer realm=\"scim\"");
            write(response, 401, "A valid SCIM bearer token is required");
            return;
        }
        long retryAfter = rateLimiter.tryAcquire("scim:token:" + client.tokenId(), REQUESTS_PER_MINUTE,
                Duration.ofMinutes(1));
        if (retryAfter > 0) {
            response.setHeader("Retry-After", String.valueOf(retryAfter));
            write(response, 429, "Too many requests");
            return;
        }
        var authentication = new UsernamePasswordAuthenticationToken(
                new ScimPrincipal(client.organizationId(), client.tokenId()), null,
                List.of(new SimpleGrantedAuthority(ScimPrincipal.AUTHORITY)));
        SecurityContextHolder.getContext().setAuthentication(authentication);
        try {
            chain.doFilter(request, response);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private static void write(HttpServletResponse response, int status, String detail) throws IOException {
        response.setStatus(status);
        response.setContentType("application/scim+json");
        response.getOutputStream().write(("{\"schemas\":[\"urn:ietf:params:scim:api:messages:2.0:Error\"],"
                + "\"status\":\"" + status + "\",\"detail\":\"" + detail + "\"}").getBytes(StandardCharsets.UTF_8));
    }
}
