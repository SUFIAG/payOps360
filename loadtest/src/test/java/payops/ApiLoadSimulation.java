package payops;

import io.gatling.javaapi.core.ChainBuilder;
import io.gatling.javaapi.core.ScenarioBuilder;
import io.gatling.javaapi.core.Simulation;
import io.gatling.javaapi.http.HttpProtocolBuilder;

import java.time.Duration;

import java.util.UUID;

import static io.gatling.javaapi.core.CoreDsl.StringBody;
import static io.gatling.javaapi.core.CoreDsl.details;
import static io.gatling.javaapi.core.CoreDsl.exec;
import static io.gatling.javaapi.core.CoreDsl.global;
import static io.gatling.javaapi.core.CoreDsl.jsonPath;
import static io.gatling.javaapi.core.CoreDsl.percent;
import static io.gatling.javaapi.core.CoreDsl.rampUsers;
import static io.gatling.javaapi.core.CoreDsl.randomSwitch;
import static io.gatling.javaapi.core.CoreDsl.scenario;
import static io.gatling.javaapi.http.HttpDsl.http;
import static io.gatling.javaapi.http.HttpDsl.status;

/**
 * Operator console traffic against the API, with the SLOs of docs/SLO.md as pass/fail
 * assertions: p95 below 500 ms, p99 below 2 s, fewer than 0.1 % failed requests.
 * <p>
 * Settings (system properties, {@code -Dname=value}):
 * <ul>
 *     <li>{@code baseUrl} API origin, default {@code http://localhost:8417}</li>
 *     <li>{@code email} / {@code password}: an ADMIN without MFA in a test tenant (required)</li>
 *     <li>{@code users}: concurrent operators, default 20</li>
 *     <li>{@code ingestPerSec}: payment ingest rate, default 20</li>
 *     <li>{@code minutes}: steady-state duration, default 5</li>
 *     <li>{@code provider}: code of an active provider in the tenant, default {@code LOADTEST}</li>
 * </ul>
 * All virtual users sign in as the same account, and the per-user API budget (600/min by
 * default) is per account: raise it on the target for the test (see loadtest/README.md).
 */
public class ApiLoadSimulation extends Simulation {

    private static final String BASE_URL = System.getProperty("baseUrl", "http://localhost:8417");
    private static final String EMAIL = System.getProperty("email", "");
    private static final String PASSWORD = System.getProperty("password", "");
    private static final int USERS = Integer.getInteger("users", 20);
    private static final int INGEST_PER_SEC = Integer.getInteger("ingestPerSec", 20);
    private static final Duration STEADY = Duration.ofMinutes(Integer.getInteger("minutes", 5));
    private static final String PROVIDER = System.getProperty("provider", "LOADTEST");

    private final HttpProtocolBuilder protocol = http.baseUrl(BASE_URL)
            .acceptHeader("application/json")
            .contentTypeHeader("application/json")
            .header("X-Requested-With", "XMLHttpRequest")
            .userAgentHeader("PayOps360-LoadTest/1.0");

    /**
     * Signs in once per virtual user, and stops the virtual user if sign-in fails. All virtual
     * users share one account, so this also exercises parallel sign-ins of one user.
     */
    private static ChainBuilder login() {
        return exec(http("login").post("/api/v1/auth/login")
                        .body(StringBody("{" + q("email") + ":" + q(EMAIL) + ","
                                + q("password") + ":" + q(PASSWORD) + "}"))
                        .check(status().is(200))
                        .check(jsonPath("$.data.accessToken").saveAs("token")))
                .exitHereIfFailed();
    }

    private static String q(String text) {
        return (char) 34 + text + (char) 34;
    }

    private static io.gatling.javaapi.http.HttpRequestActionBuilder authed(String name, String path) {
        return http(name).get(path).header("Authorization", "Bearer #{token}").check(status().is(200));
    }

    /** Console users: dashboards, lists and drill-downs, with think time. */
    private final ScenarioBuilder operators = scenario("operators")
            .exec(login())
            .during(STEADY).on(
                    randomSwitch().on(
                            percent(30.0).then(exec(authed("payments list", "/api/v1/payments?size=25"))),
                            percent(20.0).then(exec(authed("analytics overview", "/api/v1/analytics/overview"))),
                            percent(15.0).then(exec(authed("alerts", "/api/v1/alerts?size=25"))),
                            percent(10.0).then(exec(authed("incidents", "/api/v1/incidents?size=25"))),
                            percent(10.0).then(exec(authed("providers", "/api/v1/providers"))),
                            percent(10.0).then(exec(authed("recon summary", "/api/v1/reconciliation/summary"))),
                            percent(5.0).then(exec(authed("audit", "/api/v1/audit?size=25"))))
                            .pause(Duration.ofMillis(500), Duration.ofSeconds(2)));

    /** Payment feed from an integration: idempotent ingest at a constant rate. */
    private final ScenarioBuilder ingest = scenario("ingest")
            .exec(login())
            .during(STEADY).on(
                    exec(session -> session.set("key", UUID.randomUUID().toString()))
                            .exec(http("payment ingest").post("/api/v1/payments")
                                    .header("Authorization", "Bearer #{token}")
                                    .header("Idempotency-Key", "#{key}")
                                    .body(StringBody("{\"amount\":125.40,\"currency\":\"SAR\",\"providerCode\":\""
                                            + PROVIDER + "\",\"customerRef\":\"CUS-LOAD\",\"method\":\"CARD\","
                                            + "\"cardLast4\":\"4242\",\"country\":\"SA\"}"))
                                    .check(status().in(200, 201)))
                            .pause(Duration.ofSeconds(1)));

    {
        if (EMAIL.isBlank() || PASSWORD.isBlank()) {
            throw new IllegalArgumentException("Set -Demail=... and -Dpassword=... (an ADMIN without MFA)");
        }
        // Each ingest user sends about one request per second.
        int ingestUsers = Math.max(1, INGEST_PER_SEC);
        setUp(
                operators.injectOpen(rampUsers(USERS).during(Duration.ofSeconds(30))),
                ingest.injectOpen(rampUsers(ingestUsers).during(Duration.ofSeconds(30))))
                .protocols(protocol)
                .assertions(assertions());
    }

    /** SLO checks: latency over all requests, error rate per request type. */
    private static java.util.List<io.gatling.javaapi.core.Assertion> assertions() {
        java.util.List<io.gatling.javaapi.core.Assertion> checks = new java.util.ArrayList<>(java.util.List.of(
                global().responseTime().percentile(95.0).lt(500),
                global().responseTime().percentile(99.0).lt(2000)));
        for (String request : new String[]{"login", "payments list", "analytics overview", "alerts", "incidents", "providers",
                "recon summary", "audit", "payment ingest"}) {
            checks.add(details(request).failedRequests().percent().lt(0.1));
        }
        return checks;
    }
}
