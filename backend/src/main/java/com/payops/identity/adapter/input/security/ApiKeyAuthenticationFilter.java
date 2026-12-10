package com.payops.identity.adapter.input.security;

import com.payops.identity.application.port.input.ApiKeyAuthenticationUseCase;
import com.payops.identity.domain.ApiKey;
import com.payops.shared.adapter.web.AuthenticatedUser;
import com.payops.shared.adapter.web.JsonErrorWriter;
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
import java.time.Duration;
import java.util.List;

/**
 * Authenticates {@code Authorization: Bearer pok_...} API keys for server-to-server calls.
 * <ul>
 *     <li>Only the merchant API paths in {@link #ALLOWED_PREFIXES} accept a key; account, sign-in,
 *         user, security and configuration endpoints refuse it even if a scope would match.</li>
 *     <li>The principal acts as the key's creator with the key's effective scopes, so audit entries
 *         name the creator's user id and {@code api-key:<prefix>} as the actor.</li>
 *     <li>Per-key budget of {@value #REQUESTS_PER_MINUTE} requests a minute.</li>
 * </ul>
 */
@RequiredArgsConstructor
class ApiKeyAuthenticationFilter extends OncePerRequestFilter {

    static final int REQUESTS_PER_MINUTE = 600;
    static final String ROLE = "API_KEY";
    private static final String BEARER = "Bearer ";
    static final List<String> ALLOWED_PREFIXES = List.of(
            "/api/v1/payments", "/api/v1/refunds", "/api/v1/disputes", "/api/v1/payouts", "/api/v1/schedules",
            "/api/v1/reconciliation", "/api/v1/ledger", "/api/v1/analytics", "/api/v1/kyc", "/api/v1/providers");

    private final ApiKeyAuthenticationUseCase apiKeys;
    private final RateLimiter rateLimiter;
    private final JsonErrorWriter errorWriter;

    static boolean carriesApiKey(HttpServletRequest request) {
        String header = request.getHeader(HttpHeaders.AUTHORIZATION);
        return header != null && header.regionMatches(true, 0, BEARER, 0, BEARER.length())
                && header.substring(BEARER.length()).trim().startsWith(ApiKey.PREFIX);
    }

    static boolean allowedPath(String path) {
        for (String prefix : ALLOWED_PREFIXES) {
            if (path.equals(prefix) || path.startsWith(prefix + "/")) {
                return true;
            }
        }
        return false;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !carriesApiKey(request);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (!allowedPath(request.getRequestURI())) {
            errorWriter.write(response, HttpServletResponse.SC_FORBIDDEN, "API_KEY_NOT_ALLOWED",
                    "API keys cannot call this endpoint");
            return;
        }
        String raw = request.getHeader(HttpHeaders.AUTHORIZATION).substring(BEARER.length()).trim();
        var client = apiKeys.authenticate(raw).orElse(null);
        if (client == null) {
            errorWriter.write(response, HttpServletResponse.SC_UNAUTHORIZED, "API_KEY_INVALID",
                    "The API key is invalid, revoked or expired");
            return;
        }
        long retryAfter = rateLimiter.tryAcquire("api:key:" + client.keyId(), REQUESTS_PER_MINUTE,
                Duration.ofMinutes(1));
        if (retryAfter > 0) {
            response.setHeader("Retry-After", String.valueOf(retryAfter));
            errorWriter.write(response, 429, "RATE_LIMITED", "Too many requests. Try again later.");
            return;
        }
        AuthenticatedUser principal = new AuthenticatedUser(client.userId(), client.organizationId(),
                client.displayName(), client.role(), client.permissions(), null);
        var authentication = new UsernamePasswordAuthenticationToken(principal, null,
                client.permissions().stream().map(SimpleGrantedAuthority::new).toList());
        SecurityContextHolder.getContext().setAuthentication(authentication);
        try {
            chain.doFilter(request, response);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }
}
