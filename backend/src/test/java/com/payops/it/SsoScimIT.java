package com.payops.it;

import com.payops.identity.adapter.output.oidc.MockIdentityProvider;
import com.payops.identity.domain.Role;
import com.payops.identity.domain.User;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.URLDecoder;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Full OIDC sign-in against a mock identity provider on the JDK HTTP server, SSO enforcement,
 * and SCIM create / find / deactivate / group membership with a real SCIM token.
 */
class SsoScimIT extends IntegrationTestBase {

    private MockIdentityProvider idp;
    private Tenant tenant;
    private String domain;

    @BeforeEach
    void setUp() throws Exception {
        idp = new MockIdentityProvider();
        tenant = newTenant();
        domain = "sso" + UUID.randomUUID().toString().substring(0, 8) + ".test";
    }

    @AfterEach
    void tearDown() {
        idp.close();
    }

    private Response configure(boolean enforced) {
        return put("/api/v1/organization/sso", tenant.token(), """
                {"issuer":"%s","clientId":"%s","clientSecret":"%s","emailDomains":["%s"],
                 "enforced":%s,"jitProvisioning":true,"defaultRole":"ANALYST","active":true}"""
                .formatted(idp.issuer(), MockIdentityProvider.CLIENT_ID, MockIdentityProvider.CLIENT_SECRET, domain,
                        enforced));
    }

    @Test
    void ssoSignInProvisionsTheUserJustInTimeAndIssuesASession() {
        Response saved = configure(false);
        assertThat(saved.status()).isEqualTo(200);
        assertThat(saved.data()).containsEntry("hasClientSecret", true)
                .containsEntry("redirectUri", "http://localhost:3417/sso/callback")
                .doesNotContainKey("clientSecret");
        assertThat(post("/api/v1/organization/sso/test", tenant.token(), "{}").data()).containsEntry("ok", true);

        String email = "new.user@" + domain;
        Response start = post("/api/v1/auth/sso/start", null, "{\"email\":\"" + email + "\"}");
        assertThat(start.status()).isEqualTo(200);
        String authorizationUrl = (String) start.data().get("authorizationUrl");
        assertThat(authorizationUrl).startsWith(idp.issuer() + "/authorize?")
                .contains("code_challenge_method=S256", "client_id=" + MockIdentityProvider.CLIENT_ID);
        Map<String, String> query = query(authorizationUrl);
        String binding = cookie(start, "po_sso");

        idp.willIssue(idp.idToken(email, query.get("nonce"), Instant.now(), b -> { }));
        String callback = "{\"code\":\"auth-code\",\"state\":\"" + query.get("state") + "\"}";
        Response done = post("/api/v1/auth/sso/callback", null, callback, Map.of("Cookie", "po_sso=" + binding));
        assertThat(done.status()).as(done.body()).isEqualTo(200);
        assertThat(done.data()).containsEntry("status", "AUTHENTICATED");
        assertThat((String) done.data().get("accessToken")).isNotBlank();
        assertThat(cookie(done, "po_rt")).isNotBlank();
        assertThat(idp.lastTokenRequest()).contains("code_verifier=");

        // The state is single use.
        Response replay = post("/api/v1/auth/sso/callback", null, callback, Map.of("Cookie", "po_sso=" + binding));
        assertThat(replay.status()).isEqualTo(401);
        assertThat(replay.errorCode()).isEqualTo("SSO_LOGIN_FAILED");

        // The new account has no password.
        Response password = post("/api/v1/auth/login", null,
                "{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}");
        assertThat(password.status()).isEqualTo(403);
        assertThat(password.errorCode()).isEqualTo("SSO_REQUIRED");
    }

    @Test
    void callbackFromAnotherBrowserIsRefused() {
        configure(false);
        String email = "x@" + domain;
        Response start = post("/api/v1/auth/sso/start", null, "{\"email\":\"" + email + "\"}");
        Map<String, String> query = query((String) start.data().get("authorizationUrl"));
        idp.willIssue(idp.idToken(email, query.get("nonce"), Instant.now(), b -> { }));
        Response done = post("/api/v1/auth/sso/callback", null,
                "{\"code\":\"c\",\"state\":\"" + query.get("state") + "\"}");
        assertThat(done.status()).isEqualTo(401);
    }

    @Test
    void unknownDomainGetsTheSameAnswerAsAKnownOne() {
        // No domain enumeration: an unknown domain gets 200 and the console's neutral continue page.
        Response start = post("/api/v1/auth/sso/start", null, "{\"email\":\"a@nobody-" + UUID.randomUUID() + ".test\"}");
        assertThat(start.status()).isEqualTo(200);
        assertThat((String) start.data().get("authorizationUrl")).contains("/sso/continue");
    }

    @Test
    void enforcementBlocksPasswordsForNonAdminsOnly() {
        assertThat(configure(true).status()).isEqualTo(200);
        String analyst = "analyst@" + domain;
        users.save(User.register(tenant.organizationId(), analyst, "Ana Lyst", passwordHasher.hash(PASSWORD),
                Role.ANALYST, false, clock.instant()));
        Response blocked = post("/api/v1/auth/login", null,
                "{\"email\":\"" + analyst + "\",\"password\":\"" + PASSWORD + "\"}");
        assertThat(blocked.status()).isEqualTo(403);
        assertThat(blocked.errorCode()).isEqualTo("SSO_REQUIRED");

        // Break-glass: the admin still signs in with a password.
        Response admin = post("/api/v1/auth/login", null,
                "{\"email\":\"" + tenant.email() + "\",\"password\":\"" + PASSWORD + "\"}");
        assertThat(admin.status()).isEqualTo(200);
    }

    @Test
    void domainsCannotBeClaimedByTwoOrganisations() {
        assertThat(configure(false).status()).isEqualTo(200);
        Tenant other = newTenant();
        Response taken = put("/api/v1/organization/sso", other.token(), """
                {"issuer":"%s","clientId":"c","clientSecret":"s","emailDomains":["%s"]}"""
                .formatted(idp.issuer(), domain));
        assertThat(taken.status()).as(taken.toString()).isEqualTo(409);
        assertThat(taken.errorCode()).isEqualTo("SSO_DOMAIN_TAKEN");
    }

    @Test
    void scimCreatesFindsDeactivatesAndRegroupsUsers() throws Exception {
        configure(false);
        Response issued = post("/api/v1/organization/sso/scim-token", tenant.token(), "{}");
        String scimToken = (String) issued.data().get("token");
        assertThat(scimToken).startsWith("pos_scim_");

        assertThat(scim("GET", "/scim/v2/Users", null, "wrong").statusCode()).isEqualTo(401);
        assertThat(scim("GET", "/scim/v2/ServiceProviderConfig", null, scimToken).statusCode()).isEqualTo(200);

        String email = "scim.user@" + domain;
        HttpResponse<String> created = scim("POST", "/scim/v2/Users", """
                {"schemas":["urn:ietf:params:scim:schemas:core:2.0:User"],"userName":"%s","externalId":"ext-1",
                 "active":true,"name":{"givenName":"Sci","familyName":"Mer"}}""".formatted(email), scimToken);
        assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
        assertThat(created.headers().firstValue("Content-Type").orElse("")).startsWith("application/scim+json");
        String id = (String) json(created.body()).get("id");

        HttpResponse<String> found = scim("GET", "/scim/v2/Users?filter="
                + java.net.URLEncoder.encode("userName eq \"" + email + "\"", StandardCharsets.UTF_8), null, scimToken);
        assertThat(((Number) json(found.body()).get("totalResults")).intValue()).isEqualTo(1);

        HttpResponse<String> duplicate = scim("POST", "/scim/v2/Users",
                "{\"userName\":\"" + email + "\"}", scimToken);
        assertThat(duplicate.statusCode()).isEqualTo(409);
        assertThat(json(duplicate.body())).containsEntry("scimType", "uniqueness");

        HttpResponse<String> grouped = scim("PATCH", "/scim/v2/Groups/OPERATIONS_MANAGER", """
                {"schemas":["urn:ietf:params:scim:api:messages:2.0:PatchOp"],
                 "Operations":[{"op":"Add","path":"members","value":[{"value":"%s"}]}]}""".formatted(id), scimToken);
        assertThat(grouped.statusCode()).as(grouped.body()).isEqualTo(200);
        assertThat(users.findByEmail(email).orElseThrow().role()).isEqualTo(Role.OPERATIONS_MANAGER);

        HttpResponse<String> deactivated = scim("PATCH", "/scim/v2/Users/" + id, """
                {"schemas":["urn:ietf:params:scim:api:messages:2.0:PatchOp"],
                 "Operations":[{"op":"Replace","path":"active","value":"False"}]}""", scimToken);
        assertThat(deactivated.statusCode()).as(deactivated.body()).isEqualTo(200);
        assertThat(json(deactivated.body())).containsEntry("active", false);

        assertThat(scim("DELETE", "/scim/v2/Users/" + id, null, scimToken).statusCode()).isEqualTo(204);
        assertThat(users.findByEmail(email)).isPresent();

        // Another organisation's token sees nothing of this one.
        Tenant other = newTenant();
        String otherToken = (String) post("/api/v1/organization/sso/scim-token", other.token(), "{}").data().get("token");
        assertThat(scim("GET", "/scim/v2/Users/" + id, null, otherToken).statusCode()).isEqualTo(404);

        // A revoked token stops working.
        assertThat(delete("/api/v1/organization/sso/scim-token", tenant.token()).statusCode()).isEqualTo(200);
        assertThat(scim("GET", "/scim/v2/Users", null, scimToken).statusCode()).isEqualTo(401);
    }

    // ---------------------------------------------------------------- helpers

    private HttpResponse<String> scim(String method, String path, String body, String token) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("Authorization", "Bearer " + token)
                .header("Accept", "application/scim+json");
        if (body != null) {
            builder.header("Content-Type", "application/scim+json");
        }
        builder.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body));
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> delete(String path, String token) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("Authorization", "Bearer " + token).DELETE().build(), HttpResponse.BodyHandlers.ofString());
    }

    private static Map<String, Object> json(String body) {
        return org.springframework.boot.json.JsonParserFactory.getJsonParser().parseMap(body);
    }

    private static Map<String, String> query(String url) {
        String query = URI.create(url).getRawQuery();
        return Arrays.stream(query.split("&")).map(p -> p.split("=", 2))
                .collect(Collectors.toMap(p -> p[0], p -> URLDecoder.decode(p[1], StandardCharsets.UTF_8)));
    }

    private static String cookie(Response response, String name) {
        List<String> cookies = response.headers().entrySet().stream()
                .filter(e -> e.getKey().equalsIgnoreCase("Set-Cookie"))
                .flatMap(e -> e.getValue().stream()).toList();
        return cookies.stream().filter(c -> c.startsWith(name + "="))
                .map(c -> c.substring(name.length() + 1, c.indexOf(';')))
                .filter(v -> !v.isEmpty())
                .findFirst().orElse(null);
    }
}
