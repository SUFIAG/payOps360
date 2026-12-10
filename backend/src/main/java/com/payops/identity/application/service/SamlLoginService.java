package com.payops.identity.application.service;

import com.payops.identity.application.port.input.AuthOutcome;
import com.payops.identity.application.port.input.SamlLoginUseCase;
import com.payops.identity.application.port.output.SamlAssertionReplayCache;
import com.payops.identity.application.port.output.SamlProtocol;
import com.payops.identity.application.port.output.SsoConfigurationRepository;
import com.payops.identity.application.port.output.SsoLoginStateRepository;
import com.payops.identity.domain.AccountAccessDeniedException;
import com.payops.identity.domain.ActionToken;
import com.payops.identity.domain.SsoConfiguration;
import com.payops.identity.domain.SsoLoginException;
import com.payops.identity.domain.SsoLoginState;
import com.payops.shared.domain.QuotaExceededException;
import com.payops.shared.application.RequestContext;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

/**
 * SAML 2.0 Web Browser SSO, SP-initiated only (an unsolicited, IdP-initiated response has no
 * InResponseTo and is refused).
 *
 * <p>At the ACS: the Response's InResponseTo and the RelayState must name one unexpired, unused
 * attempt started from this console (consumed atomically); the organisation's active SAML
 * configuration then decides issuer, certificates and audience, and the assertion is verified by
 * {@link SamlProtocol#verify}. Its ID is accepted once ({@link SamlAssertionReplayCache}). The
 * verified e-mail and name are parked under a two-minute, single-use hand-off code and the
 * browser goes to the console, which redeems the code with the browser binding cookie. Only then
 * is the shared federated sign-in run (domain check, JIT provisioning, session).
 */
@Service
@RequiredArgsConstructor
@Transactional(noRollbackFor = {SsoLoginException.class, AccountAccessDeniedException.class,
        QuotaExceededException.class})
public class SamlLoginService implements SamlLoginUseCase {

    /** Tolerated clock difference with the identity provider. */
    static final Duration CLOCK_SKEW = Duration.ofMinutes(2);

    private final SsoConfigurationRepository configurations;
    private final SsoLoginStateRepository states;
    private final SamlAssertionReplayCache replayCache;
    private final SamlProtocol saml;
    private final FederatedSignIn federated;
    private final SsoSettings settings;
    private final Clock clock;

    @Override
    public String serviceProviderMetadata() {
        return saml.serviceProviderMetadata(settings.samlEntityId(), settings.samlAcsUrl());
    }

    @Override
    public String consume(String samlResponse, String relayState, RequestContext context) {
        try {
            String handoff = verify(samlResponse, relayState, context);
            return settings.redirectUri() + "?saml=" + URLEncoder.encode(handoff, StandardCharsets.UTF_8);
        } catch (SsoLoginException e) {
            return settings.redirectUri() + "?error=sso_failed";
        }
    }

    private String verify(String samlResponse, String relayState, RequestContext context) {
        if (SsoLoginService.blankOrHuge(relayState)) {
            throw federated.failure(null, null, "SAML_RELAY_STATE_MISSING", context);
        }
        String requestId;
        try {
            requestId = saml.inResponseTo(samlResponse);
        } catch (SsoLoginException e) {
            throw federated.failure(null, null, e.reason(), context);
        }
        Instant now = clock.instant();
        SsoLoginState login = states.consumeSaml(requestId, ActionToken.hash(relayState), now)
                .orElseThrow(() -> federated.failure(null, null, "INVALID_STATE", context));
        long organizationId = login.organizationId();
        SsoConfiguration config = configurations.find(organizationId)
                .filter(c -> c.active() && c.usesSaml())
                .orElseThrow(() -> federated.failure(organizationId, null, "SSO_INACTIVE", context));

        SamlProtocol.VerifiedAssertion assertion;
        try {
            assertion = saml.verify(samlResponse, new SamlProtocol.Expectations(config.samlIdpEntityId(),
                    config.samlCertificates(), settings.samlEntityId(), settings.samlAcsUrl(), requestId, now,
                    CLOCK_SKEW));
        } catch (SsoLoginException e) {
            throw federated.failure(organizationId, null, e.reason(), context);
        }
        if (!replayCache.firstUse(organizationId, assertion.assertionId(), assertion.expiresAt(), now)) {
            throw federated.failure(organizationId, assertion.email(), "SAML_ASSERTION_REPLAYED", context);
        }
        String handoff = SsoLoginService.randomToken();
        String email = assertion.email() == null ? null : truncate(assertion.email(), 320);
        String name = assertion.name() == null ? null : truncate(assertion.name(), 200);
        states.attachHandoff(login.id(), ActionToken.hash(handoff), email, name, now.plus(SsoLoginState.HANDOFF_TTL));
        return handoff;
    }

    @Override
    public AuthOutcome.Authenticated complete(String handoffCode, String browserBinding, RequestContext context) {
        if (SsoLoginService.blankOrHuge(handoffCode)) {
            throw federated.failure(null, null, "MISSING_PARAMETERS", context);
        }
        SsoLoginState.SamlHandoff handoff = states.consumeHandoff(ActionToken.hash(handoffCode), clock.instant())
                .orElseThrow(() -> federated.failure(null, null, "INVALID_HANDOFF", context));
        long organizationId = handoff.organizationId();
        if (SsoLoginService.blankOrHuge(browserBinding)
                || !SsoLoginService.constantTimeEquals(ActionToken.hash(browserBinding), handoff.browserHash())) {
            throw federated.failure(organizationId, handoff.email(), "BROWSER_MISMATCH", context);
        }
        SsoConfiguration config = configurations.find(organizationId)
                .filter(c -> c.active() && c.usesSaml())
                .orElseThrow(() -> federated.failure(organizationId, null, "SSO_INACTIVE", context));
        return federated.signIn(config, handoff.email(), null, handoff.name(), context);
    }

    private static String truncate(String value, int max) {
        return value.length() > max ? value.substring(0, max) : value;
    }
}
