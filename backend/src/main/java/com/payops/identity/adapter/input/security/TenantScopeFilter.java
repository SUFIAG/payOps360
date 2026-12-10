package com.payops.identity.adapter.input.security;

import com.payops.shared.adapter.persistence.TenantScope;
import com.payops.shared.adapter.web.AuthenticatedUser;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * Sets the row-level-security scope of the request thread once authentication is known:
 * <ul>
 *     <li>authenticated API call: the caller's organisation only;</li>
 *     <li>SCIM call ({@code /scim/v2/**}) with a valid SCIM token: the token's organisation only;
 *         without one: no tenant rows;</li>
 *     <li>sign-in, recovery and onboarding endpoints ({@code /api/v1/auth/**}) and non-API paths:
 *         system scope, because they resolve users and tokens across tenants by design;</li>
 *     <li>any other unauthenticated API call: no tenant rows.</li>
 * </ul>
 */
class TenantScopeFilter extends OncePerRequestFilter {

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        String path = request.getRequestURI();
        if (auth != null && auth.getPrincipal() instanceof AuthenticatedUser user) {
            TenantScope.tenant(user.organizationId());
        } else if (auth != null && auth.getPrincipal() instanceof ScimPrincipal scim) {
            TenantScope.tenant(scim.organizationId());
        } else if (ScimTokenAuthenticationFilter.isScimPath(request)) {
            TenantScope.none();
        } else if (path.startsWith("/api/v1/auth/") || path.startsWith("/api/v1/webhooks/") || !path.startsWith("/api/")) {
            TenantScope.system();
        } else {
            TenantScope.none();
        }
        try {
            chain.doFilter(request, response);
        } finally {
            TenantScope.clear();
        }
    }
}
