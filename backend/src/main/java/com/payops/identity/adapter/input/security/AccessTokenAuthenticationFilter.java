package com.payops.identity.adapter.input.security;

import com.payops.identity.adapter.output.security.JwtTokenService;
import com.payops.identity.application.port.input.SessionValidationUseCase;
import com.payops.shared.adapter.web.AuthenticatedUser;
import com.payops.shared.adapter.web.JsonErrorWriter;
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
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Authenticates Bearer access tokens. Besides signature/expiry/type checks,
 * the referenced server-side session must still be active. The session is checked on every
 * request (a primary-key lookup) and never cached, so logout, refresh-token reuse, password
 * change and admin revocation take effect on the very next request on every API node.
 */
@RequiredArgsConstructor
class AccessTokenAuthenticationFilter extends OncePerRequestFilter {

    private static final String BEARER = "Bearer ";
    /** Paths reachable while a password change is pending. */
    private static final Set<String> PASSWORD_CHANGE_ALLOWED = Set.of(
            "/api/v1/account/me", "/api/v1/account/password", "/api/v1/auth/logout");

    private final JwtTokenService tokens;
    private final SessionValidationUseCase sessionValidation;
    private final JsonErrorWriter errorWriter;

    /** SCIM requests carry a SCIM token, not an access token; {@link ScimTokenAuthenticationFilter} owns them. */
    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return ScimTokenAuthenticationFilter.isScimPath(request) || ApiKeyAuthenticationFilter.carriesApiKey(request);
    }

    /**
     * Long-lived responses (the SSE stream) end with an ASYNC dispatch, and a failure with an ERROR
     * dispatch, through the same security chain. Without the original authentication the
     * authorization filter denies that dispatch and tries to write a 401 on a response that is
     * already committed, which logged an ERROR every time a stream closed. These dispatches reuse
     * the authentication of the request that started them (kept as a request attribute) instead.
     */
    static final String AUTHENTICATION_ATTRIBUTE = AccessTokenAuthenticationFilter.class.getName() + ".AUTHENTICATION";

    @Override
    protected boolean shouldNotFilterAsyncDispatch() {
        return false;
    }

    @Override
    protected boolean shouldNotFilterErrorDispatch() {
        return false;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (request.getDispatcherType() != jakarta.servlet.DispatcherType.REQUEST) {
            Object original = request.getAttribute(AUTHENTICATION_ATTRIBUTE);
            if (original instanceof UsernamePasswordAuthenticationToken restored) {
                SecurityContextHolder.getContext().setAuthentication(restored);
                try {
                    chain.doFilter(request, response);
                } finally {
                    SecurityContextHolder.clearContext();
                }
            } else {
                chain.doFilter(request, response);
            }
            return;
        }
        String header = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (header == null || !header.startsWith(BEARER)) {
            chain.doFilter(request, response);
            return;
        }
        var claims = tokens.parseAccessToken(header.substring(BEARER.length()).trim()).orElse(null);
        if (claims == null || !sessionActive(claims.sessionId())) {
            errorWriter.write(response, HttpServletResponse.SC_UNAUTHORIZED, "TOKEN_INVALID",
                    "Your session is invalid or has expired");
            return;
        }
        if (claims.passwordChangeRequired() && !PASSWORD_CHANGE_ALLOWED.contains(request.getRequestURI())) {
            errorWriter.write(response, HttpServletResponse.SC_FORBIDDEN, "PASSWORD_CHANGE_REQUIRED",
                    "You must change your password before continuing");
            return;
        }

        AuthenticatedUser principal = new AuthenticatedUser(claims.userId(), claims.organizationId(), claims.email(),
                claims.role(), claims.permissions(), claims.sessionId());
        List<SimpleGrantedAuthority> authorities = claims.permissions().stream()
                .map(SimpleGrantedAuthority::new)
                .toList();
        var authentication = new UsernamePasswordAuthenticationToken(principal, null, authorities);
        SecurityContextHolder.getContext().setAuthentication(authentication);
        request.setAttribute(AUTHENTICATION_ATTRIBUTE, authentication);
        try {
            chain.doFilter(request, response);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private boolean sessionActive(UUID sessionId) {
        return sessionValidation.isSessionActive(sessionId);
    }
}
