package com.payops.identity.adapter.output.oidc;

import com.payops.identity.application.port.output.OidcProvider;
import com.payops.identity.domain.IdentityProviderUnavailableException;
import com.payops.identity.domain.SsoLoginException;
import io.jsonwebtoken.Jwts;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Date;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class HttpOidcProviderTest {

    private static final Instant NOW = Instant.parse("2026-12-07T10:00:00Z");
    private static final String NONCE = "nonce-123";

    private MockIdentityProvider idp;
    private HttpOidcProvider provider;
    private OidcProvider.Discovery discovery;

    @BeforeEach
    void start() throws Exception {
        idp = new MockIdentityProvider();
        provider = new HttpOidcProvider(HttpClient.newHttpClient(), JsonMapper.builder().build(),
                Clock.fixed(NOW, ZoneOffset.UTC), true);
        discovery = provider.discover(idp.issuer());
    }

    @AfterEach
    void stop() {
        idp.close();
    }

    @Test
    void discoveryReadsTheEndpoints() {
        assertThat(discovery.issuer()).isEqualTo(idp.issuer());
        assertThat(discovery.authorizationEndpoint()).isEqualTo(idp.issuer() + "/authorize");
        assertThat(discovery.tokenEndpoint()).isEqualTo(idp.issuer() + "/token");
        assertThat(discovery.jwksUri()).isEqualTo(idp.issuer() + "/jwks");
    }

    @Test
    void discoveryRejectsADifferentIssuer() throws Exception {
        try (MockIdentityProvider other = new MockIdentityProvider()) {
            other.announceIssuer("https://evil.example.com");
            assertThatThrownBy(() -> provider.discover(other.issuer()))
                    .isInstanceOf(IdentityProviderUnavailableException.class);
        }
    }

    @Test
    void plainHttpIsRefusedOutsideDevAndTest() {
        HttpOidcProvider strict = new HttpOidcProvider(HttpClient.newHttpClient(), JsonMapper.builder().build(),
                Clock.fixed(NOW, ZoneOffset.UTC), false);
        assertThatThrownBy(() -> strict.discover(idp.issuer())).hasMessageContaining("https");
    }

    @Test
    void validTokenIsAccepted() {
        var claims = provider.verifyIdToken(discovery, idp.idToken("dana@acme.com", NONCE, NOW, b -> { }),
                MockIdentityProvider.CLIENT_ID, NONCE);
        assertThat(claims.email()).isEqualTo("dana@acme.com");
        assertThat(claims.emailVerified()).isTrue();
        assertThat(claims.name()).isEqualTo("Test Person");
        assertThat(claims.subject()).isEqualTo("subject-dana@acme.com");
    }

    @Test
    void badNonceIsRejected() {
        String token = idp.idToken("dana@acme.com", "another-nonce", NOW, b -> { });
        assertReason(token, "NONCE_MISMATCH");
    }

    @Test
    void wrongAudienceIsRejected() {
        String token = idp.idToken("dana@acme.com", NONCE, NOW,
                b -> b.audience().single("someone-else"));
        assertReason(token, "WRONG_AUDIENCE");
    }

    @Test
    void extraAudienceNeedsAuthorisedPartyOfThisClient() {
        String token = idp.idToken("dana@acme.com", NONCE, NOW,
                b -> b.audience().add("other-api").and().claim("azp", "other-api"));
        assertReason(token, "WRONG_AUDIENCE");
    }

    @Test
    void expiredTokenIsRejected() {
        String token = idp.idToken("dana@acme.com", NONCE, NOW.minusSeconds(900),
                b -> b.expiration(Date.from(NOW.minusSeconds(120))));
        assertReason(token, "TOKEN_EXPIRED");
    }

    @Test
    void expiryWithinTheClockSkewIsTolerated() {
        String token = idp.idToken("dana@acme.com", NONCE, NOW.minusSeconds(600),
                b -> b.expiration(Date.from(NOW.minusSeconds(30))));
        assertThat(provider.verifyIdToken(discovery, token, MockIdentityProvider.CLIENT_ID, NONCE).email())
                .isEqualTo("dana@acme.com");
    }

    @Test
    void tokenIssuedInTheFutureIsRejected() {
        String token = idp.idToken("dana@acme.com", NONCE, NOW.plusSeconds(600), b -> { });
        assertThatThrownBy(() -> provider.verifyIdToken(discovery, token, MockIdentityProvider.CLIENT_ID, NONCE))
                .isInstanceOf(SsoLoginException.class);
    }

    @Test
    void wrongIssuerIsRejected() {
        String token = idp.idToken("dana@acme.com", NONCE, NOW, b -> b.issuer("https://evil.example.com"));
        assertReason(token, "WRONG_ISSUER");
    }

    @Test
    void unknownKeyIdIsRejectedAfterOneJwksRefetch() {
        String token = idp.idToken("dana@acme.com", NONCE, NOW, b -> b.header().keyId("unknown").and());
        int before = idp.jwksFetches();
        assertReason(token, "UNKNOWN_KEY");
        // At most the cached fetch plus one forced refresh.
        assertThat(idp.jwksFetches() - before).isBetween(1, 2);
    }

    @Test
    void rotatedKeyIsPickedUpByRefetchingTheJwks() {
        // Prime the cache with key1.
        provider.verifyIdToken(discovery, idp.idToken("dana@acme.com", NONCE, NOW, b -> { }),
                MockIdentityProvider.CLIENT_ID, NONCE);
        idp.publish("k2", idp.key2.getPublic());
        String token = idp.idToken("dana@acme.com", NONCE, NOW,
                b -> b.header().keyId("k2").and().signWith(idp.key2.getPrivate(), Jwts.SIG.RS256));
        assertThat(provider.verifyIdToken(discovery, token, MockIdentityProvider.CLIENT_ID, NONCE).email())
                .isEqualTo("dana@acme.com");
    }

    @Test
    void wrongSignatureIsRejected() {
        String token = idp.idToken("dana@acme.com", NONCE, NOW, b -> b.signWith(idp.key2.getPrivate(), Jwts.SIG.RS256));
        assertThatThrownBy(() -> provider.verifyIdToken(discovery, token, MockIdentityProvider.CLIENT_ID, NONCE))
                .isInstanceOf(SsoLoginException.class);
    }

    @Test
    void symmetricAlgorithmsAreRefused() {
        String token = idp.idToken("dana@acme.com", NONCE, NOW,
                b -> b.signWith(Jwts.SIG.HS256.key().build(), Jwts.SIG.HS256));
        assertReason(token, "UNSUPPORTED_ALGORITHM");
    }

    @Test
    void unsignedTokensAreRefused() {
        String token = Jwts.builder().issuer(idp.issuer()).audience().add(MockIdentityProvider.CLIENT_ID).and()
                .issuedAt(Date.from(NOW)).expiration(Date.from(NOW.plusSeconds(300))).claim("nonce", NONCE)
                .compact();
        assertThatThrownBy(() -> provider.verifyIdToken(discovery, token, MockIdentityProvider.CLIENT_ID, NONCE))
                .isInstanceOf(SsoLoginException.class);
    }

    @Test
    void codeExchangeUsesClientSecretPostAndPkce() {
        String idToken = idp.idToken("dana@acme.com", NONCE, NOW, b -> { });
        idp.willIssue(idToken);
        String returned = provider.exchangeCode(discovery, MockIdentityProvider.CLIENT_ID,
                MockIdentityProvider.CLIENT_SECRET, "auth-code", "verifier-xyz", "http://localhost:3000/sso/callback");
        assertThat(returned).isEqualTo(idToken);
        assertThat(idp.lastTokenRequest())
                .contains("grant_type=authorization_code", "code=auth-code", "code_verifier=verifier-xyz",
                        "client_id=" + MockIdentityProvider.CLIENT_ID,
                        "redirect_uri=http%3A%2F%2Flocalhost%3A3000%2Fsso%2Fcallback");
    }

    @Test
    void rejectedCodeExchangeFails() {
        idp.willIssue("x");
        assertThatThrownBy(() -> provider.exchangeCode(discovery, MockIdentityProvider.CLIENT_ID, "wrong", "c", "v",
                "http://localhost:3000/sso/callback"))
                .isInstanceOfSatisfying(SsoLoginException.class,
                        e -> assertThat(e.reason()).isEqualTo("TOKEN_EXCHANGE_FAILED"));
    }

    @Test
    void emailVerifiedMayArriveAsAString() {
        assertThat(HttpOidcProvider.booleanClaim("false")).isFalse();
        assertThat(HttpOidcProvider.booleanClaim("True")).isTrue();
        assertThat(HttpOidcProvider.booleanClaim(Boolean.TRUE)).isTrue();
        assertThat(HttpOidcProvider.booleanClaim(null)).isNull();
    }

    private void assertReason(String token, String reason) {
        assertThatThrownBy(() -> provider.verifyIdToken(discovery, token, MockIdentityProvider.CLIENT_ID, NONCE))
                .isInstanceOfSatisfying(SsoLoginException.class, e -> assertThat(e.reason()).isEqualTo(reason));
    }
}
