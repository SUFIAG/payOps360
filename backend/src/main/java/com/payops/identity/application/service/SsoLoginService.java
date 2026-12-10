package com.payops.identity.application.service;

import com.payops.audit.domain.AuditAction;
import com.payops.audit.domain.AuditOutcome;
import com.payops.identity.application.port.input.AuthOutcome;
import com.payops.identity.application.port.input.SsoLoginUseCase;
import com.payops.identity.application.port.output.OidcProvider;
import com.payops.identity.application.port.output.SamlProtocol;
import com.payops.identity.application.port.output.SecretCipher;
import com.payops.identity.application.port.output.SsoConfigurationRepository;
import com.payops.identity.application.port.output.SsoLoginStateRepository;
import com.payops.identity.domain.AccountAccessDeniedException;
import com.payops.identity.domain.ActionToken;
import com.payops.identity.domain.EmailAddress;
import com.payops.identity.domain.SsoConfiguration;
import com.payops.identity.domain.SsoLoginException;
import com.payops.identity.domain.SsoLoginState;
import com.payops.shared.application.RequestContext;
import com.payops.shared.domain.DomainException;
import com.payops.shared.domain.QuotaExceededException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Map;
import java.util.Optional;

/**
 * Single sign-on start for both protocols, and the OpenID Connect callback (authorisation code
 * flow with PKCE (S256), nonce and a single-use, ten-minute {@code state} that is also bound to
 * the browser that started the flow by an HttpOnly cookie, which stops login CSRF and injected
 * authorisation codes). SAML responses are handled by {@link SamlLoginService}.
 *
 * <p>Start never reveals whether an e-mail domain uses single sign-on: an unknown domain gets
 * the same answer shape (a redirect URL, to the console's neutral {@code /sso/continue} page,
 * and a browser binding cookie) as a known one, the web adapter pads both to the same minimum
 * response time, and the endpoint is rate limited per IP. SSO_DISCOVERY is audited only when a
 * real configuration matched.
 */
@Service
@RequiredArgsConstructor
@Transactional(noRollbackFor = {SsoLoginException.class, AccountAccessDeniedException.class,
        QuotaExceededException.class})
public class SsoLoginService implements SsoLoginUseCase {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int MAX_PARAMETER_LENGTH = 4096;

    private final SsoConfigurationRepository configurations;
    private final SsoLoginStateRepository states;
    private final OidcProvider oidc;
    private final SamlProtocol saml;
    private final SecretCipher cipher;
    private final FederatedSignIn federated;
    private final SsoSettings settings;
    private final Clock clock;

    @Override
    public SsoStart start(String email, RequestContext context) {
        String normalized;
        try {
            normalized = EmailAddress.normalize(email);
        } catch (DomainException e) {
            return neutral();
        }
        Optional<SsoConfiguration> found = configurations.findActiveByDomain(SsoConfiguration.domainOf(normalized));
        if (found.isEmpty()) {
            return neutral();
        }
        SsoConfiguration config = found.get();
        Instant now = clock.instant();
        states.deleteExpired(now.minus(Duration.ofHours(1)));
        String state = randomToken();
        String browserBinding = randomToken();
        String url;
        if (config.usesSaml()) {
            String requestId = "_" + HexFormat.of().formatHex(randomBytes(20));
            states.save(SsoLoginState.saml(config.organizationId(), ActionToken.hash(state),
                    ActionToken.hash(browserBinding), requestId, now));
            url = saml.authnRequestUrl(config.samlSsoUrl(), requestId, settings.samlEntityId(), settings.samlAcsUrl(),
                    state, now);
        } else {
            OidcProvider.Discovery discovery = oidc.discover(config.issuer());
            String nonce = randomToken();
            String verifier = randomToken();
            states.save(new SsoLoginState(null, config.organizationId(), ActionToken.hash(state),
                    ActionToken.hash(browserBinding), nonce, cipher.encrypt(verifier), now.plus(SsoLoginState.TTL), now));
            url = discovery.authorizationEndpoint()
                    + (discovery.authorizationEndpoint().contains("?") ? "&" : "?")
                    + "response_type=code"
                    + "&client_id=" + encode(config.clientId())
                    + "&redirect_uri=" + encode(settings.redirectUri())
                    + "&scope=" + encode("openid email profile")
                    + "&state=" + encode(state)
                    + "&nonce=" + encode(nonce)
                    + "&code_challenge=" + encode(s256(verifier))
                    + "&code_challenge_method=S256"
                    + "&login_hint=" + encode(normalized);
        }
        federated.audit(config.organizationId(), null, normalized, AuditAction.SSO_DISCOVERY, AuditOutcome.SUCCESS,
                context, Map.of("protocol", config.protocol().name()));
        return new SsoStart(url, browserBinding);
    }

    /** Same shape as a real start: a URL and a (useless) binding secret. Nothing is stored or audited. */
    private SsoStart neutral() {
        return new SsoStart(settings.continueUrl() + "?flow=" + randomToken(), randomToken());
    }

    @Override
    public AuthOutcome.Authenticated complete(String code, String state, String browserBinding,
                                              RequestContext context) {
        if (blankOrHuge(code) || blankOrHuge(state)) {
            throw federated.failure(null, null, "MISSING_PARAMETERS", context);
        }
        Instant now = clock.instant();
        SsoLoginState login = states.consume(ActionToken.hash(state), now)
                .orElseThrow(() -> federated.failure(null, null, "INVALID_STATE", context));
        long organizationId = login.organizationId();
        if (blankOrHuge(browserBinding) || !constantTimeEquals(ActionToken.hash(browserBinding), login.browserHash())) {
            throw federated.failure(organizationId, null, "BROWSER_MISMATCH", context);
        }
        SsoConfiguration config = configurations.find(organizationId)
                .filter(c -> c.active() && !c.usesSaml())
                .orElseThrow(() -> federated.failure(organizationId, null, "SSO_INACTIVE", context));

        OidcProvider.IdTokenClaims claims;
        try {
            OidcProvider.Discovery discovery = oidc.discover(config.issuer());
            String idToken = oidc.exchangeCode(discovery, config.clientId(), cipher.decrypt(config.clientSecretEncrypted()),
                    code.trim(), cipher.decrypt(login.codeVerifierEncrypted()), settings.redirectUri());
            claims = oidc.verifyIdToken(discovery, idToken, config.clientId(), login.nonce());
        } catch (SsoLoginException e) {
            throw federated.failure(organizationId, null, e.reason(), context);
        } catch (DomainException e) {
            throw federated.failure(organizationId, null, "PROVIDER_UNAVAILABLE", context);
        }
        return federated.signIn(config, claims.email(), claims.emailVerified(), displayName(claims), context);
    }

    static String displayName(OidcProvider.IdTokenClaims claims) {
        String name = claims.name();
        if (name == null || name.isBlank()) {
            String given = claims.givenName() == null ? "" : claims.givenName().trim();
            String family = claims.familyName() == null ? "" : claims.familyName().trim();
            name = (given + " " + family).trim();
        }
        return name;
    }

    static boolean blankOrHuge(String value) {
        return value == null || value.isBlank() || value.length() > MAX_PARAMETER_LENGTH;
    }

    static boolean constantTimeEquals(String a, String b) {
        return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
    }

    static String randomToken() {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(randomBytes(32));
    }

    private static byte[] randomBytes(int length) {
        byte[] bytes = new byte[length];
        RANDOM.nextBytes(bytes);
        return bytes;
    }

    static String s256(String verifier) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
