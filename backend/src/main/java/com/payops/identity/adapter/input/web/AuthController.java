package com.payops.identity.adapter.input.web;

import com.payops.identity.adapter.config.SecurityProperties;
import com.payops.identity.adapter.config.SsoProperties;
import com.payops.identity.application.port.input.AuthOutcome;
import com.payops.identity.application.port.input.AuthenticationUseCase;
import com.payops.identity.application.port.input.InvitationUseCase;
import com.payops.identity.application.port.input.MfaEnrollment;
import com.payops.identity.application.port.input.SamlLoginUseCase;
import com.payops.identity.application.port.input.SsoLoginUseCase;
import com.payops.identity.application.port.input.UserView;
import com.payops.shared.adapter.web.ApiResponse;
import com.payops.shared.adapter.web.ClientInfo;
import com.payops.shared.application.RequestContext;
import com.payops.shared.domain.UnauthorizedException;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.ResponseCookie;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * Authentication endpoints. The refresh token never appears in a response
 * body: it travels only in an HttpOnly, SameSite=Strict cookie scoped to
 * this controller's path.
 */
@Tag(name = "Authentication")
@RestController
@RequestMapping("/api/v1/auth")
@RequiredArgsConstructor
class AuthController {

    static final String REFRESH_COOKIE = "po_rt";
    static final String SESSION_HINT_COOKIE = "po_session";
    /** Binds an SSO sign-in to the browser that started it; read only by the callback. */
    static final String SSO_BINDING_COOKIE = "po_sso";
    private static final String SSO_PATH = "/api/v1/auth/sso";
    private static final String REFRESH_PATH = "/api/v1/auth";
    private static final String CSRF_HEADER_VALUE = "payops";

    private final AuthenticationUseCase authentication;
    private final InvitationUseCase invitations;
    private final SsoLoginUseCase sso;
    private final SamlLoginUseCase saml;
    private final SecurityProperties properties;
    private final SsoProperties ssoProperties;

    @PostMapping("/login")
    ApiResponse<AuthResponse> login(@Valid @RequestBody LoginRequest request, HttpServletRequest http,
                                    HttpServletResponse response) {
        return ApiResponse.ok(toResponse(authentication.login(request.email(), request.password(), context(http)), response));
    }

    @PostMapping("/mfa/verify")
    ApiResponse<AuthResponse> verifyMfa(@Valid @RequestBody MfaRequest request, HttpServletRequest http,
                                        HttpServletResponse response) {
        return ApiResponse.ok(toResponse(authentication.completeMfa(request.challengeToken(), request.code(), context(http)), response));
    }

    @PostMapping("/mfa/enroll/start")
    ApiResponse<MfaEnrollment> startEnrollment(@Valid @RequestBody ChallengeRequest request, HttpServletRequest http) {
        return ApiResponse.ok(authentication.beginEnrollment(request.challengeToken(), context(http)));
    }

    @PostMapping("/mfa/enroll/confirm")
    ApiResponse<AuthResponse> confirmEnrollment(@Valid @RequestBody MfaEnrolRequest request, HttpServletRequest http,
                                                HttpServletResponse response) {
        return ApiResponse.ok(toResponse(authentication.completeEnrollment(request.challengeToken(), request.code(),
                request.emailCode(), context(http)), response));
    }

    /**
     * Activates an invited account with the chosen password, then signs the
     * user in exactly like {@link #login} (MFA enrolment follows the
     * organisation's policy).
     */
    @PostMapping("/invitations/accept")
    ApiResponse<AuthResponse> acceptInvitation(@Valid @RequestBody AcceptInvitationRequest request,
                                               HttpServletRequest http, HttpServletResponse response) {
        RequestContext context = context(http);
        String email = invitations.accept(request.token(), request.password(), context);
        return ApiResponse.ok(toResponse(authentication.login(email, request.password(), context), response));
    }

    /**
     * Starts single sign-on for the e-mail's domain. The browser is sent to
     * {@code authorizationUrl}; a short-lived HttpOnly cookie ties the attempt to this browser.
     * Known and unknown domains get the same status, body shape and cookie (an unknown domain's
     * URL is the console's neutral /sso/continue page), and both are padded to the same minimum
     * response time with a little jitter, so the endpoint does not reveal which domains use SSO.
     */
    @PostMapping("/sso/start")
    ApiResponse<SsoStartResponse> startSso(@Valid @RequestBody SsoStartRequest request, HttpServletRequest http,
                                           HttpServletResponse response) {
        long started = System.nanoTime();
        SsoLoginUseCase.SsoStart start = sso.start(request.email(), context(http));
        response.addHeader(HttpHeaders.SET_COOKIE, ResponseCookie.from(SSO_BINDING_COOKIE, start.browserBinding())
                .httpOnly(true).secure(properties.cookieSecure()).sameSite("Strict").path(SSO_PATH)
                .maxAge(Duration.ofMinutes(10)).build().toString());
        padResponseTime(started);
        return ApiResponse.ok(new SsoStartResponse(start.authorizationUrl()));
    }

    private void padResponseTime(long startedNanos) {
        long minimum = ssoProperties.startMinResponseTime().toNanos();
        if (minimum <= 0) {
            return;
        }
        long jitter = java.util.concurrent.ThreadLocalRandom.current().nextLong(minimum / 5 + 1);
        long remaining = minimum + jitter - (System.nanoTime() - startedNanos);
        if (remaining > 0) {
            try {
                java.util.concurrent.TimeUnit.NANOSECONDS.sleep(remaining);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    /**
     * Completes single sign-on with the {@code code} and {@code state} the identity provider
     * returned to the web console's /sso/callback page. Answers like {@link #login}.
     */
    @PostMapping("/sso/callback")
    ApiResponse<AuthResponse> completeSso(@Valid @RequestBody SsoCallbackRequest request,
                                          @CookieValue(name = SSO_BINDING_COOKIE, required = false) String binding,
                                          HttpServletRequest http, HttpServletResponse response) {
        response.addHeader(HttpHeaders.SET_COOKIE, ResponseCookie.from(SSO_BINDING_COOKIE, "")
                .httpOnly(true).secure(properties.cookieSecure()).sameSite("Strict").path(SSO_PATH)
                .maxAge(0).build().toString());
        return ApiResponse.ok(toResponse(sso.complete(request.code(), request.state(), binding, context(http)), response));
    }

    /** SAML service provider metadata for the identity provider to import. */
    @GetMapping(value = "/sso/saml/metadata", produces = "application/samlmetadata+xml")
    ResponseEntity<String> samlMetadata() {
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("application/samlmetadata+xml"))
                .body(saml.serviceProviderMetadata());
    }

    /**
     * SAML Assertion Consumer Service (HTTP-POST binding). The identity provider's auto-submitted
     * form lands here; after verification the browser is sent (303) to the console's callback page
     * with a one-time hand-off code, or with a generic error.
     */
    @PostMapping(value = "/sso/saml/acs", consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE)
    ResponseEntity<Void> samlAcs(@RequestParam(name = "SAMLResponse", required = false) String samlResponse,
                                 @RequestParam(name = "RelayState", required = false) String relayState,
                                 HttpServletRequest http) {
        String target = saml.consume(samlResponse, relayState, context(http));
        return ResponseEntity.status(HttpStatus.SEE_OTHER).header(HttpHeaders.LOCATION, target).build();
    }

    /**
     * Completes SAML sign-in with the hand-off code from the ACS redirect and the browser binding
     * cookie set at start. Answers like {@link #login}.
     */
    @PostMapping("/sso/saml/complete")
    ApiResponse<AuthResponse> completeSaml(@Valid @RequestBody SamlCompleteRequest request,
                                           @CookieValue(name = SSO_BINDING_COOKIE, required = false) String binding,
                                           HttpServletRequest http, HttpServletResponse response) {
        response.addHeader(HttpHeaders.SET_COOKIE, ResponseCookie.from(SSO_BINDING_COOKIE, "")
                .httpOnly(true).secure(properties.cookieSecure()).sameSite("Strict").path(SSO_PATH)
                .maxAge(0).build().toString());
        return ApiResponse.ok(toResponse(saml.complete(request.handoff(), binding, context(http)), response));
    }

    @PostMapping("/refresh")
    ApiResponse<AuthResponse> refresh(@CookieValue(name = REFRESH_COOKIE, required = false) String refreshToken,
                                      @RequestHeader(name = "X-Requested-With", required = false) String requestedWith,
                                      HttpServletRequest http, HttpServletResponse response) {
        requireCsrfHeader(requestedWith);
        try {
            return ApiResponse.ok(toResponse(authentication.refresh(refreshToken, context(http)), response));
        } catch (UnauthorizedException ex) {
            clearCookies(response);
            throw ex;
        }
    }

    @PostMapping("/logout")
    ApiResponse<Void> logout(@CookieValue(name = REFRESH_COOKIE, required = false) String refreshToken,
                             @RequestHeader(name = "X-Requested-With", required = false) String requestedWith,
                             HttpServletRequest http, HttpServletResponse response) {
        requireCsrfHeader(requestedWith);
        authentication.logout(refreshToken, context(http));
        clearCookies(response);
        return ApiResponse.ok(null);
    }

    // ------------------------------------------------------------------------

    private AuthResponse toResponse(AuthOutcome outcome, HttpServletResponse response) {
        if (outcome instanceof AuthOutcome.MfaRequired mfa) {
            return new AuthResponse("MFA_REQUIRED", null, null, null, null, mfa.challengeToken(),
                    mfa.enrollmentRequired(), List.of());
        }
        AuthOutcome.Authenticated auth = (AuthOutcome.Authenticated) outcome;
        writeCookies(response, auth.refreshToken(), auth.refreshTokenExpiresAt());
        return new AuthResponse("AUTHENTICATED", auth.accessToken(), auth.accessTokenExpiresAt(), auth.user(),
                auth.organizationName(), null, false, auth.recoveryCodes());
    }

    private void writeCookies(HttpServletResponse response, String refreshToken, Instant expiresAt) {
        Duration maxAge = Duration.between(Instant.now(), expiresAt);
        response.addHeader(HttpHeaders.SET_COOKIE, ResponseCookie.from(REFRESH_COOKIE, refreshToken)
                .httpOnly(true).secure(properties.cookieSecure()).sameSite("Strict").path(REFRESH_PATH)
                .maxAge(maxAge).build().toString());
        // Non-sensitive hint so the web tier can redirect unauthenticated visitors early.
        response.addHeader(HttpHeaders.SET_COOKIE, ResponseCookie.from(SESSION_HINT_COOKIE, "1")
                .httpOnly(true).secure(properties.cookieSecure()).sameSite("Strict").path("/")
                .maxAge(maxAge).build().toString());
    }

    private void clearCookies(HttpServletResponse response) {
        response.addHeader(HttpHeaders.SET_COOKIE, ResponseCookie.from(REFRESH_COOKIE, "")
                .httpOnly(true).secure(properties.cookieSecure()).sameSite("Strict").path(REFRESH_PATH)
                .maxAge(0).build().toString());
        response.addHeader(HttpHeaders.SET_COOKIE, ResponseCookie.from(SESSION_HINT_COOKIE, "")
                .httpOnly(true).secure(properties.cookieSecure()).sameSite("Strict").path("/")
                .maxAge(0).build().toString());
    }

    private static void requireCsrfHeader(String requestedWith) {
        if (!CSRF_HEADER_VALUE.equals(requestedWith)) {
            throw new UnauthorizedException("CSRF_CHECK_FAILED", "Missing anti-forgery header");
        }
    }

    private static RequestContext context(HttpServletRequest request) {
        ClientInfo info = ClientInfo.from(request);
        return new RequestContext(info.ipAddress(), info.userAgent());
    }

    // ------------------------------------------------------------------ DTOs

    record LoginRequest(@NotBlank @Email @Size(max = 320) String email,
                        @NotBlank @Size(max = 200) String password) {
    }

    record AcceptInvitationRequest(@NotBlank @Size(max = 128) String token,
                                   @NotBlank @Size(max = 200) String password) {
    }

    record ChallengeRequest(@NotBlank @Size(max = 2048) String challengeToken) {
    }

    record MfaRequest(@NotBlank @Size(max = 2048) String challengeToken,
                      @NotBlank @Size(max = 32) String code) {
    }

    /** {@code emailCode} is required when the enrolment start answered {@code emailCodeRequired: true}. */
    record MfaEnrolRequest(@NotBlank @Size(max = 2048) String challengeToken,
                           @NotBlank @Size(max = 32) String code,
                           @Size(max = 20) String emailCode) {
    }

    record SsoStartRequest(@NotBlank @Email @Size(max = 320) String email) {
    }

    record SsoStartResponse(String authorizationUrl) {
    }

    record SamlCompleteRequest(@NotBlank @Size(max = 256) String handoff) {
    }

    record SsoCallbackRequest(@NotBlank @Size(max = 4096) String code, @NotBlank @Size(max = 256) String state) {
    }

    record AuthResponse(String status, String accessToken, Instant accessTokenExpiresAt, UserView user,
                        String organizationName, String challengeToken, boolean mfaEnrollmentRequired,
                        List<String> recoveryCodes) {
    }
}
