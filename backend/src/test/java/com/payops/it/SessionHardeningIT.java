package com.payops.it;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Findings from the internal penetration test of 10 December 2026:
 * <ul>
 *   <li>an access token kept working for up to 10 seconds after logout or revocation (session cache);</li>
 *   <li>inside the 10-second rotation grace window, replaying a rotated refresh token from another
 *       client did not revoke the family, so a thief who rotated first kept the session.</li>
 * </ul>
 */
class SessionHardeningIT extends IntegrationTestBase {

    private static final Map<String, String> BROWSER = Map.of("X-Requested-With", "payops", "User-Agent", "Browser/1.0");
    private static final Map<String, String> ATTACKER = Map.of("X-Requested-With", "payops", "User-Agent", "curl/8.0",
            "X-Forwarded-For", "203.0.113.50");

    @Test
    void accessTokenStopsWorkingOnTheRequestAfterLogout() {
        Tenant tenant = newTenant();
        Response login = loginAgain(tenant);
        String refresh = refreshCookie(login);
        String token = accessToken(login);
        assertThat(get("/api/v1/payments", token).status()).isEqualTo(200);

        Response logout = post("/api/v1/auth/logout", token, "", with(BROWSER, refresh));
        assertThat(logout.status()).as(logout.body()).isEqualTo(200);
        assertThat(get("/api/v1/payments", token).status()).isEqualTo(401);
    }

    @Test
    void replayFromAnotherClientInsideTheGraceWindowRevokesTheFamily() {
        Tenant tenant = newTenant();
        String stolen = refreshCookie(loginAgain(tenant));

        Response thief = post("/api/v1/auth/refresh", null, "", with(ATTACKER, stolen));
        assertThat(thief.status()).as(thief.body()).isEqualTo(200);
        String thiefRefresh = refreshCookie(thief);
        String thiefToken = (String) thief.data().get("accessToken");

        // The victim's browser presents the same (now rotated) token a moment later.
        assertThat(post("/api/v1/auth/refresh", null, "", with(BROWSER, stolen)).status()).isEqualTo(401);

        assertThat(post("/api/v1/auth/refresh", null, "", with(ATTACKER, thiefRefresh)).status()).isEqualTo(401);
        assertThat(get("/api/v1/payments", thiefToken).status()).isEqualTo(401);
    }

    @Test
    void sameBrowserRaceInsideTheGraceWindowKeepsTheSession() {
        Tenant tenant = newTenant();
        String first = refreshCookie(loginAgain(tenant));

        Response tabOne = post("/api/v1/auth/refresh", null, "", with(BROWSER, first));
        assertThat(tabOne.status()).isEqualTo(200);
        assertThat(post("/api/v1/auth/refresh", null, "", with(BROWSER, first)).status()).isEqualTo(401);

        assertThat(post("/api/v1/auth/refresh", null, "", with(BROWSER, refreshCookie(tabOne))).status()).isEqualTo(200);
    }

    private Response loginAgain(Tenant tenant) {
        Response login = post("/api/v1/auth/login", null,
                "{\"email\":\"" + tenant.email() + "\",\"password\":\"" + PASSWORD + "\"}", BROWSER);
        assertThat(login.status()).isEqualTo(200);
        return login;
    }

    private static String accessToken(Response response) {
        return (String) response.data().get("accessToken");
    }

    private static String refreshCookie(Response response) {
        List<String> cookies = response.headers().getOrDefault("set-cookie", List.of());
        return cookies.stream().filter(c -> c.startsWith("po_rt=")).map(c -> c.substring(0, c.indexOf(';')))
                .findFirst().orElseThrow(() -> new AssertionError("no refresh cookie in " + cookies));
    }

    private static Map<String, String> with(Map<String, String> headers, String cookie) {
        Map<String, String> all = new java.util.HashMap<>(headers);
        all.put("Cookie", cookie);
        return all;
    }
}
