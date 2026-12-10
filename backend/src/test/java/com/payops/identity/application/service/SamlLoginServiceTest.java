package com.payops.identity.application.service;

import com.payops.audit.domain.AuditAction;
import com.payops.audit.domain.AuditEntry;
import com.payops.identity.adapter.output.saml.SamlTestIdp;
import com.payops.identity.application.port.input.SsoLoginUseCase;
import com.payops.identity.application.port.output.SamlAssertionReplayCache;
import com.payops.identity.application.port.output.SsoLoginStateRepository;
import com.payops.identity.domain.Role;
import com.payops.identity.domain.SsoConfiguration;
import com.payops.identity.domain.SsoLoginException;
import com.payops.identity.domain.SsoLoginState;
import com.payops.identity.domain.SsoProtocol;
import com.payops.shared.application.RequestContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * SAML start, ACS and hand-off rules with in-memory adapters and the real XML verifier.
 * The final session issuance is covered by {@code SamlSsoIT}.
 */
class SamlLoginServiceTest {

    private static final RequestContext CONTEXT = new RequestContext("10.0.0.1", "test");
    private static final long ORG = 7;

    private final IdentityFakes fakes = new IdentityFakes();
    private final SsoSettings settings = new SsoSettings("https://console.test", false);
    private final States states = new States();
    private final Set<String> seenAssertions = new HashSet<>();
    private final SamlAssertionReplayCache replay = (org, id, expires, now) -> seenAssertions.add(org + ":" + id);
    private final SamlTestIdp idp = SamlTestIdp.primary();
    private final FederatedSignIn federated = new FederatedSignIn(fakes.users, null, fakes.tokens, null,
            fakes.auditTrail, fakes.clock);
    private SsoLoginService starts;
    private SamlLoginService service;

    @BeforeEach
    void setUp() {
        fakes.ssoConfigurations.save(new SsoConfiguration(ORG, null, null, null, List.of("acme.test"), false, true,
                Role.ANALYST, true, fakes.clock.instant(), null, SsoProtocol.SAML, SamlTestIdp.ENTITY_ID,
                "https://idp.test/sso", List.of(idp.certificatePem())));
        starts = new SsoLoginService(fakes.ssoConfigurations, states, null, SamlTestIdp.protocol(), null, federated,
                settings, fakes.clock);
        service = new SamlLoginService(fakes.ssoConfigurations, states, replay, SamlTestIdp.protocol(), federated,
                settings, fakes.clock);
    }

    /** Starts a sign-in and returns [requestId, relayState, browserBinding]. */
    private String[] start() {
        SsoLoginUseCase.SsoStart start = starts.start("dana@acme.test", CONTEXT);
        assertThat(start.authorizationUrl()).startsWith("https://idp.test/sso?SAMLRequest=");
        String relay = URLDecoder.decode(start.authorizationUrl().substring(
                start.authorizationUrl().indexOf("RelayState=") + 11), StandardCharsets.UTF_8);
        SsoLoginState state = states.saved.get(states.saved.size() - 1);
        return new String[]{state.samlRequestId(), relay, start.browserBinding()};
    }

    private SamlTestIdp.Spec spec(String requestId) {
        SamlTestIdp.Spec spec = new SamlTestIdp.Spec(requestId, settings.samlAcsUrl(), settings.samlEntityId(),
                "dana@acme.test");
        spec.issuedAt = fakes.clock.instant();
        return spec;
    }

    private String handoffFrom(String redirect) {
        assertThat(redirect).startsWith("https://console.test/sso/callback?saml=");
        return URLDecoder.decode(redirect.substring(redirect.indexOf("saml=") + 5), StandardCharsets.UTF_8);
    }

    private List<String> failureReasons() {
        return fakes.audit.stream().filter(e -> e.action() == AuditAction.SSO_LOGIN_FAILED)
                .map(e -> e.details().get("reason")).toList();
    }

    @Test
    void startAuditsDiscoveryAndUnknownDomainsGetTheSameShapeWithoutAudit() {
        start();
        assertThat(fakes.audit).extracting(AuditEntry::action).containsExactly(AuditAction.SSO_DISCOVERY);

        SsoLoginUseCase.SsoStart unknown = starts.start("someone@unknown-domain.test", CONTEXT);
        assertThat(unknown.authorizationUrl()).startsWith("https://console.test/sso/continue?flow=");
        assertThat(unknown.browserBinding()).hasSize(43);
        assertThat(fakes.audit).hasSize(1);
        assertThat(states.saved).hasSize(1);
    }

    @Test
    void validResponseYieldsAOneTimeHandoffBoundToTheBrowser() {
        String[] s = start();
        String redirect = service.consume(idp.response(spec(s[0])), s[1], CONTEXT);
        String handoff = handoffFrom(redirect);

        // Another browser (no or wrong binding cookie) cannot redeem it, and the code is then spent.
        assertThatThrownBy(() -> service.complete(handoff, "wrong-binding", CONTEXT))
                .isInstanceOf(SsoLoginException.class);
        assertThat(failureReasons()).containsExactly("BROWSER_MISMATCH");
        assertThatThrownBy(() -> service.complete(handoff, s[2], CONTEXT)).isInstanceOf(SsoLoginException.class);
        assertThat(failureReasons()).containsExactly("BROWSER_MISMATCH", "INVALID_HANDOFF");
    }

    @Test
    void handoffExpiresAfterTwoMinutes() {
        String[] s = start();
        String handoff = handoffFrom(service.consume(idp.response(spec(s[0])), s[1], CONTEXT));
        fakes.clock.advance(Duration.ofMinutes(3));
        assertThatThrownBy(() -> service.complete(handoff, s[2], CONTEXT)).isInstanceOf(SsoLoginException.class);
        assertThat(failureReasons()).containsExactly("INVALID_HANDOFF");
    }

    @Test
    void replayedAssertionIdIsRefused() {
        String[] first = start();
        SamlTestIdp.Spec spec = spec(first[0]);
        handoffFrom(service.consume(idp.response(spec), first[1], CONTEXT));

        // Same assertion ID inside a fresh, otherwise valid response for a new attempt.
        String[] second = start();
        SamlTestIdp.Spec again = spec(second[0]);
        again.assertionId = spec.assertionId;
        assertThat(service.consume(idp.response(again), second[1], CONTEXT))
                .isEqualTo("https://console.test/sso/callback?error=sso_failed");
        assertThat(failureReasons()).containsExactly("SAML_ASSERTION_REPLAYED");
    }

    @Test
    void responseIsAcceptedOncePerAttemptAndNeedsTheRelayState() {
        String[] s = start();
        String response = idp.response(spec(s[0]));
        assertThat(service.consume(response, "forged-relay", CONTEXT)).endsWith("error=sso_failed");
        assertThat(failureReasons()).containsExactly("INVALID_STATE");
        handoffFrom(service.consume(response, s[1], CONTEXT));
        assertThat(service.consume(response, s[1], CONTEXT)).endsWith("error=sso_failed");
        assertThat(failureReasons()).containsExactly("INVALID_STATE", "INVALID_STATE");
    }

    @Test
    void unsolicitedAndBadlySignedResponsesAreAuditedWithTheirReason() {
        String[] s = start();
        assertThat(service.consume(SamlTestIdp.other().response(spec(s[0])), s[1], CONTEXT)).endsWith("error=sso_failed");
        SamlTestIdp.Spec unsolicited = spec("");
        assertThat(service.consume(idp.response(unsolicited), s[1], CONTEXT)).endsWith("error=sso_failed");
        assertThat(failureReasons()).containsExactly("SAML_SIGNATURE_INVALID", "SAML_UNSOLICITED");
    }

    @Test
    void attemptsOfAnOrganisationThatSwitchedBackToOidcAreRefused() {
        String[] s = start();
        fakes.ssoConfigurations.save(new SsoConfiguration(ORG, "https://oidc.test", "c", "enc", List.of("acme.test"),
                false, true, Role.ANALYST, true, fakes.clock.instant(), null));
        assertThat(service.consume(idp.response(spec(s[0])), s[1], CONTEXT)).endsWith("error=sso_failed");
        assertThat(failureReasons()).containsExactly("SSO_INACTIVE");
    }

    /** In-memory sso_login_states. */
    private final class States implements SsoLoginStateRepository {
        final List<SsoLoginState> saved = new ArrayList<>();
        final Set<Long> consumed = new HashSet<>();
        final List<Object[]> handoffs = new ArrayList<>();
        long nextId = 1;

        @Override
        public void save(SsoLoginState s) {
            saved.add(new SsoLoginState(nextId++, s.organizationId(), s.stateHash(), s.browserHash(), s.nonce(),
                    s.codeVerifierEncrypted(), s.expiresAt(), s.createdAt(), s.protocol(), s.samlRequestId()));
        }

        @Override
        public Optional<SsoLoginState> consume(String stateHash, Instant now) {
            return Optional.empty();
        }

        @Override
        public Optional<SsoLoginState> consumeSaml(String requestId, String stateHash, Instant now) {
            Optional<SsoLoginState> found = saved.stream().filter(s -> requestId.equals(s.samlRequestId())
                    && s.stateHash().equals(stateHash) && s.expiresAt().isAfter(now) && !consumed.contains(s.id()))
                    .findFirst();
            found.ifPresent(s -> consumed.add(s.id()));
            return found;
        }

        @Override
        public void attachHandoff(long stateId, String handoffHash, String email, String name, Instant expiresAt) {
            handoffs.add(new Object[]{stateId, handoffHash, email, name, expiresAt, false});
        }

        @Override
        public Optional<SsoLoginState.SamlHandoff> consumeHandoff(String handoffHash, Instant now) {
            for (Object[] h : handoffs) {
                if (h[1].equals(handoffHash) && !(Boolean) h[5] && ((Instant) h[4]).isAfter(now)) {
                    h[5] = true;
                    SsoLoginState state = saved.stream().filter(s -> s.id().equals(h[0])).findFirst().orElseThrow();
                    return Optional.of(new SsoLoginState.SamlHandoff(state.id(), state.organizationId(),
                            state.browserHash(), (String) h[2], (String) h[3]));
                }
            }
            return Optional.empty();
        }

        @Override
        public int deleteExpired(Instant before) {
            return 0;
        }
    }
}
