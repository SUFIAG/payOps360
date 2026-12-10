package com.payops.identity.adapter.input.security;

import com.payops.shared.adapter.web.AuthenticatedUser;
import com.payops.shared.adapter.web.JsonErrorWriter;
import com.payops.shared.application.RateLimiter;
import com.payops.shared.domain.RateLimitExceededException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Duration;
import java.util.List;

/**
 * Throttles unauthenticated auth endpoints per client IP and the rest of the
 * API per authenticated user. Recovery and onboarding endpoints (which send
 * e-mail or redeem one-time tokens) get an additional, stricter IP budget.
 * Budgets live in the shared {@link RateLimiter} (Redis when configured), so they hold
 * across every backend instance. Opening the live stream counts against the user budget.
 */
@RequiredArgsConstructor
class RateLimitFilter extends OncePerRequestFilter {

    static final String AUTH_CONFIG_PATH = "/api/v1/auth/config";
    private static final List<String> RECOVERY_PREFIXES = List.of(
            "/api/v1/auth/password/", "/api/v1/auth/invitations/", "/api/v1/auth/signup",
            "/api/v1/auth/verify-email");

    private static final Duration MINUTE = Duration.ofMinutes(1);
    static final String SSO_START_PATH = "/api/v1/auth/sso/start";
    private static final int SSO_START_MIN_PER_IP_PER_MINUTE = 30;

    private final RateLimiter limiter;
    private final int authPerIpPerMinute;
    private final int recoveryPerIpPerMinute;
    static final String WEBHOOK_PREFIX = "/api/v1/webhooks/";
    private static final int WEBHOOKS_PER_ENDPOINT_PER_MINUTE = 3000;
    private static final int WEBHOOKS_PER_IP_PER_MINUTE = 6000;
    /** Unauthenticated public endpoints (platform status page and feed). */
    static final String PUBLIC_PREFIX = "/api/v1/public/";
    private static final int PUBLIC_PER_IP_PER_MINUTE = 120;
    private final int apiPerUserPerMinute;
    private final JsonErrorWriter errorWriter;

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        try {
            String path = request.getRequestURI();
            if (path.startsWith("/api/v1/auth/") && !path.equals(AUTH_CONFIG_PATH)) {
                String ip = request.getRemoteAddr();
                limiter.acquire("auth:ip:" + ip, authPerIpPerMinute, MINUTE);
                if (RECOVERY_PREFIXES.stream().anyMatch(path::startsWith)) {
                    limiter.acquire("recovery:ip:" + ip, recoveryPerIpPerMinute, MINUTE);
                }
                if (path.equals(SSO_START_PATH)) {
                    // Discovery by e-mail domain: its own budget, generous enough for many users behind one NAT.
                    limiter.acquire("sso-start:ip:" + ip, Math.max(SSO_START_MIN_PER_IP_PER_MINUTE,
                            recoveryPerIpPerMinute), MINUTE);
                }
            } else if (path.startsWith(PUBLIC_PREFIX)) {
                // The status page auto-refreshes every 60 s; 120 per minute per IP leaves room for many tabs.
                limiter.acquire("public:ip:" + request.getRemoteAddr(), PUBLIC_PER_IP_PER_MINUTE, MINUTE);
            } else if (path.startsWith(WEBHOOK_PREFIX)) {
                // Provider webhooks carry no user. Limit per endpoint (the path holds the endpoint id) and per
                // source IP, high enough for provider bursts and retries, low enough to blunt signature guessing.
                limiter.acquire("webhook:path:" + path, WEBHOOKS_PER_ENDPOINT_PER_MINUTE, MINUTE);
                limiter.acquire("webhook:ip:" + request.getRemoteAddr(), WEBHOOKS_PER_IP_PER_MINUTE, MINUTE);
            } else if (path.startsWith("/api/")) {
                Authentication auth = SecurityContextHolder.getContext().getAuthentication();
                // API keys have their own per-key budget in ApiKeyAuthenticationFilter.
                if (auth != null && auth.getPrincipal() instanceof AuthenticatedUser user
                        && !ApiKeyAuthenticationFilter.ROLE.equals(user.role())) {
                    limiter.acquire("api:user:" + user.userId(), apiPerUserPerMinute, MINUTE);
                }
            }
        } catch (RateLimitExceededException ex) {
            response.setHeader("Retry-After", String.valueOf(ex.retryAfterSeconds()));
            errorWriter.write(response, 429, "RATE_LIMITED", "Too many requests. Try again later.");
            return;
        }
        chain.doFilter(request, response);
    }
}
