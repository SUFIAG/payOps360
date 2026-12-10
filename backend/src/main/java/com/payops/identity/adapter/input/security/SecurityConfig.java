package com.payops.identity.adapter.input.security;

import com.payops.identity.adapter.config.OnboardingProperties;
import com.payops.identity.adapter.config.SecurityProperties;
import com.payops.identity.adapter.output.security.JwtTokenService;
import com.payops.identity.application.port.input.ApiKeyAuthenticationUseCase;
import com.payops.identity.application.port.input.ScimTokenAuthenticationUseCase;
import com.payops.identity.application.port.input.SessionValidationUseCase;
import com.payops.shared.adapter.web.JsonErrorWriter;
import com.payops.shared.application.RateLimiter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.header.writers.DelegatingRequestMatcherHeaderWriter;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter;
import org.springframework.security.web.header.writers.StaticHeadersWriter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.time.Duration;
import java.util.List;

/**
 * Stateless API security:
 * <ul>
 *   <li>Bearer access tokens (15 min) + rotating refresh token in an
 *       HttpOnly, SameSite=Strict cookie scoped to /api/v1/auth.</li>
 *   <li>Cookie-authenticated endpoints additionally require the
 *       {@code X-Requested-With} header (CSRF defence: not settable cross-site
 *       without a CORS pre-flight that is restricted to known origins).</li>
 *   <li>Permission-based method security on every controller.</li>
 *   <li>{@code /scim/v2/**} accepts only an organisation's SCIM token (authority
 *       SCIM_PROVISIONING), rate limited per token.</li>
 *   <li>{@code Authorization: Bearer pok_...} API keys reach only the merchant API paths, with the
 *       key's scopes (see {@link ApiKeyAuthenticationFilter}).</li>
 *   <li>Strict security headers, CORS allow-list, no server sessions.</li>
 * </ul>
 */
@Configuration
@EnableMethodSecurity
class SecurityConfig {

    private static final String[] PUBLIC_AUTH = {
            "/api/v1/auth/login",
            "/api/v1/auth/mfa/verify",
            "/api/v1/auth/mfa/enroll/start",
            "/api/v1/auth/mfa/enroll/confirm",
            "/api/v1/auth/refresh",
            "/api/v1/auth/logout",
            "/api/v1/auth/password/forgot",
            "/api/v1/auth/password/reset",
            "/api/v1/auth/invitations/accept",
            "/api/v1/auth/signup",
            "/api/v1/auth/verify-email",
            "/api/v1/auth/verify-email/resend",
            "/api/v1/auth/sso/start",
            "/api/v1/auth/sso/callback",
            "/api/v1/auth/sso/saml/acs",
            "/api/v1/auth/sso/saml/complete",
            // Provider webhooks authenticate by signature, checked by the connector module.
            "/api/v1/webhooks/**"
    };
    private static final String[] API_DOCS = {"/swagger-ui/**", "/swagger-ui.html", "/api-docs/**"};
    private static final String[] PUBLIC_AUTH_READ = {
            RateLimitFilter.AUTH_CONFIG_PATH,
            "/api/v1/auth/invitations/*",
            "/api/v1/auth/sso/saml/metadata"
    };
    /** The identity provider's auto-submitted form posts here cross-origin; it is not a CORS call. */
    private static final String SAML_ACS = "/api/v1/auth/sso/saml/acs";

    static boolean isLocalPrometheusScrape(jakarta.servlet.http.HttpServletRequest request) {
        if (!"/actuator/prometheus".equals(request.getRequestURI()) || request.getHeader("X-Forwarded-For") != null) {
            return false;
        }
        try {
            return java.net.InetAddress.getByName(request.getRemoteAddr()).isLoopbackAddress();
        } catch (java.net.UnknownHostException e) {
            return false;
        }
    }

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, JwtTokenService tokens,
                                            SessionValidationUseCase sessionValidation, JsonErrorWriter errorWriter,
                                            SecurityProperties properties, OnboardingProperties onboarding,
                                            Environment environment, RateLimiter rateLimiter,
                                            ScimTokenAuthenticationUseCase scimTokens,
                                            ApiKeyAuthenticationUseCase apiKeys)
            throws Exception {
        boolean apiDocsPublic = environment.acceptsProfiles(Profiles.of("dev"));
        var tokenFilter = new AccessTokenAuthenticationFilter(tokens, sessionValidation, errorWriter);
        var scimFilter = new ScimTokenAuthenticationFilter(scimTokens, rateLimiter);
        var apiKeyFilter = new ApiKeyAuthenticationFilter(apiKeys, rateLimiter, errorWriter);
        var rateLimitFilter = new RateLimitFilter(rateLimiter,
                properties.rateLimit().loginPerIpPerMinute(),
                Math.max(1, onboarding.recoveryPerIpPerMinute()),
                properties.rateLimit().apiPerUserPerMinute(),
                errorWriter);

        http
                .csrf(AbstractHttpConfigurer::disable)
                .cors(cors -> cors.configurationSource(corsConfigurationSource(properties)))
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .headers(headers -> headers
                        .contentTypeOptions(c -> { })
                        .frameOptions(f -> f.deny())
                        .httpStrictTransportSecurity(h -> h.includeSubDomains(true).maxAgeInSeconds(31_536_000))
                        .referrerPolicy(r -> r.policy(ReferrerPolicyHeaderWriter.ReferrerPolicy.NO_REFERRER))
                        .addHeaderWriter(new DelegatingRequestMatcherHeaderWriter(
                                request -> request.getRequestURI().startsWith("/api/v1/"),
                                new StaticHeadersWriter("Content-Security-Policy",
                                        "default-src 'none'; frame-ancestors 'none'; base-uri 'none'")))
                        .addHeaderWriter(new StaticHeadersWriter("Permissions-Policy",
                                "camera=(), microphone=(), geolocation=(), payment=()"))
                        .addHeaderWriter(new StaticHeadersWriter("Cross-Origin-Opener-Policy", "same-origin"))
                        .addHeaderWriter(new StaticHeadersWriter("Cache-Control", "no-store")))
                .exceptionHandling(e -> e
                        .authenticationEntryPoint((req, res, ex) -> errorWriter.write(res, 401, "UNAUTHENTICATED",
                                "Authentication is required"))
                        .accessDeniedHandler((req, res, ex) -> errorWriter.write(res, 403, "FORBIDDEN",
                                "You do not have permission to perform this action")))
                .authorizeHttpRequests(auth -> {
                    auth.requestMatchers(HttpMethod.OPTIONS, "/**").permitAll()
                            .requestMatchers(HttpMethod.POST, PUBLIC_AUTH).permitAll()
                            .requestMatchers(HttpMethod.GET, PUBLIC_AUTH_READ).permitAll()
                            // Public platform status page and its feed (no tenant data; rate limited per IP).
                            .requestMatchers(HttpMethod.GET, RateLimitFilter.PUBLIC_PREFIX + "**").permitAll()
                            .requestMatchers("/actuator/health/**", "/actuator/info").permitAll()
                            // The metrics sidecar (ADOT collector) scrapes over loopback inside the task.
                            // A proxied request always carries X-Forwarded-For, so it never matches.
                            .requestMatchers(SecurityConfig::isLocalPrometheusScrape).permitAll();
                    if (apiDocsPublic) {
                        // Swagger UI is a dev-profile convenience; outside dev these paths fall through to denyAll.
                        auth.requestMatchers(API_DOCS).permitAll();
                    }
                    auth.requestMatchers("/scim/v2/**").hasAuthority(ScimPrincipal.AUTHORITY)
                            .requestMatchers("/actuator/**").hasAuthority("USER_MANAGE")
                            .requestMatchers("/api/**").authenticated()
                            .anyRequest().denyAll();
                })
                .addFilterBefore(tokenFilter, UsernamePasswordAuthenticationFilter.class)
                .addFilterBefore(scimFilter, AccessTokenAuthenticationFilter.class)
                .addFilterBefore(apiKeyFilter, AccessTokenAuthenticationFilter.class)
                .addFilterAfter(rateLimitFilter, AccessTokenAuthenticationFilter.class)
                .addFilterAfter(new TenantScopeFilter(), RateLimitFilter.class);
        return http.build();
    }

    private CorsConfigurationSource corsConfigurationSource(SecurityProperties properties) {
        CorsConfiguration config = new CorsConfiguration();
        config.setAllowedOrigins(properties.allowedOrigins());
        config.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        config.setAllowedHeaders(List.of("Authorization", "Content-Type", "X-Requested-With", "X-Correlation-Id",
                "Idempotency-Key"));
        config.setExposedHeaders(List.of("X-Correlation-Id", "Retry-After"));
        config.setAllowCredentials(true);
        config.setMaxAge(Duration.ofHours(1));
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/api/**", config);
        // No CORS processing for the SAML ACS: the IdP's form POST carries the IdP's Origin, would
        // otherwise be refused, and the endpoint only answers with a redirect (no readable data).
        return request -> SAML_ACS.equals(request.getRequestURI()) ? null : source.getCorsConfiguration(request);
    }
}
