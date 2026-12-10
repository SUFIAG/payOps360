package com.payops.it;

import com.payops.identity.application.port.output.OrganizationRepository;
import com.payops.identity.application.port.output.PasswordHasher;
import com.payops.identity.application.port.output.UserRepository;
import com.payops.identity.domain.Organization;
import com.payops.identity.domain.Role;
import com.payops.identity.domain.User;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.json.JsonParserFactory;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.util.Map;
import java.util.UUID;

/**
 * Boots the whole application on a random port against a real PostgreSQL with all
 * Flyway migrations applied. The database is a throw-away Testcontainers instance;
 * set PAYOPS_IT_DB_URL (plus PAYOPS_IT_DB_USERNAME / PAYOPS_IT_DB_PASSWORD) to use an
 * existing empty database instead, e.g. on a machine without Docker.
 *
 * Tests talk HTTP to the running server, so the full filter chain (security, rate
 * limits, error envelope) is exercised. Every test creates its own tenant, so tests
 * are independent and can share one database.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
public abstract class IntegrationTestBase {

    static final String PASSWORD = "It#Passw0rd-" + UUID.randomUUID().toString().substring(0, 8);
    private static final String EXTERNAL_DB = System.getenv("PAYOPS_IT_DB_URL");
    private static final PostgreSQLContainer<?> POSTGRES;

    static {
        if (EXTERNAL_DB == null || EXTERNAL_DB.isBlank()) {
            POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");
            POSTGRES.start();
        } else {
            POSTGRES = null;
        }
    }

    /**
     * Migrations run as the database owner; the application connects as a separate,
     * least-privilege login (provisioned by AppRoleProvisioner), exactly like production.
     * Row-level security and the audit triggers are therefore enforced in these tests.
     */
    static final String APP_LOGIN = "payops_it_app";
    static final String APP_PASSWORD = "It-app-" + UUID.randomUUID();

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        if (POSTGRES != null) {
            registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
            registry.add("spring.flyway.user", POSTGRES::getUsername);
            registry.add("spring.flyway.password", POSTGRES::getPassword);
        } else {
            registry.add("spring.datasource.url", () -> EXTERNAL_DB);
            registry.add("spring.flyway.user", () -> env("PAYOPS_IT_DB_USERNAME", "postgres"));
            registry.add("spring.flyway.password", () -> env("PAYOPS_IT_DB_PASSWORD", ""));
        }
        registry.add("spring.datasource.username", () -> APP_LOGIN);
        registry.add("spring.datasource.password", () -> APP_PASSWORD);
    }

    @LocalServerPort
    int port;
    @Autowired
    OrganizationRepository organizations;
    @Autowired
    UserRepository users;
    @Autowired
    PasswordHasher passwordHasher;
    @Autowired
    Clock clock;

    final HttpClient http = HttpClient.newHttpClient();

    /** A fresh tenant with one admin user (MFA optional); returns a logged-in session. */
    Tenant newTenant() {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        Organization org = organizations.save(new Organization(null, UUID.randomUUID(), "IT Org " + suffix,
                "it-org-" + suffix, false, false, "USD"));
        String email = "admin-" + suffix + "@it.payops.test";
        users.save(User.register(org.id(), email, "IT Admin", passwordHasher.hash(PASSWORD), Role.ADMIN, false,
                clock.instant()));
        Response login = post("/api/v1/auth/login", null, "{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}");
        if (login.status() != 200) {
            throw new IllegalStateException("Login failed: " + login.body());
        }
        return new Tenant(org.id(), email, (String) login.data().get("accessToken"));
    }

    void createProvider(Tenant tenant, String code) {
        Response created = post("/api/v1/providers", tenant.token(), """
                {"code":"%s","name":"Provider %s","type":"PAYMENT_GATEWAY","region":"SA",
                 "slaLatencyMs":800,"slaSuccessRate":99.5,"costBps":25}""".formatted(code, code));
        if (created.status() >= 300) {
            throw new IllegalStateException("Provider creation failed: " + created.body());
        }
    }

    Response get(String path, String token) {
        return send(request(path, token).GET().build());
    }

    Response get(String path, String token, Map<String, String> headers) {
        HttpRequest.Builder builder = request(path, token).GET();
        headers.forEach(builder::setHeader);
        return send(builder.build());
    }

    Response deleteRequest(String path, String token) {
        return send(request(path, token).DELETE().build());
    }

    Response put(String path, String token, String json) {
        return send(request(path, token).header("Content-Type", "application/json")
                .PUT(HttpRequest.BodyPublishers.ofString(json)).build());
    }

    Response post(String path, String token, String json) {
        return post(path, token, json, Map.of());
    }

    Response post(String path, String token, String json, Map<String, String> headers) {
        HttpRequest.Builder builder = request(path, token)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json));
        headers.forEach(builder::setHeader);
        return send(builder.build());
    }

    /** Multipart upload of one text file plus plain form fields. */
    Response upload(String path, String token, Map<String, String> fields, String fileName, String content) {
        String crlf = String.valueOf((char) 13) + (char) 10;
        String quote = String.valueOf((char) 34);
        String boundary = "----payops" + UUID.randomUUID();
        StringBuilder body = new StringBuilder();
        fields.forEach((name, value) -> body.append("--").append(boundary).append(crlf)
                .append("Content-Disposition: form-data; name=").append(quote).append(name).append(quote)
                .append(crlf).append(crlf).append(value).append(crlf));
        body.append("--").append(boundary).append(crlf)
                .append("Content-Disposition: form-data; name=").append(quote).append("file").append(quote)
                .append("; filename=").append(quote).append(fileName).append(quote).append(crlf)
                .append("Content-Type: text/csv").append(crlf).append(crlf)
                .append(content).append(crlf)
                .append("--").append(boundary).append("--").append(crlf);
        return send(request(path, token)
                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .POST(HttpRequest.BodyPublishers.ofString(body.toString()))
                .build());
    }

    private HttpRequest.Builder request(String path, String token) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("X-Requested-With", "XMLHttpRequest");
        if (token != null) {
            builder.header("Authorization", "Bearer " + token);
        }
        return builder;
    }

    private Response send(HttpRequest request) {
        try {
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            return new Response(response.statusCode(), response.body(), response.headers().map());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String env(String name, String fallback) {
        String value = System.getenv(name);
        return value == null ? fallback : value;
    }

    record Tenant(long organizationId, String email, String token) {
    }

    record Response(int status, String body, Map<String, java.util.List<String>> headers) {

        Map<String, Object> json() {
            return body == null || body.isBlank() ? Map.of() : JsonParserFactory.getJsonParser().parseMap(body);
        }

        @SuppressWarnings("unchecked")
        Map<String, Object> data() {
            return (Map<String, Object>) json().get("data");
        }

        @SuppressWarnings("unchecked")
        String errorCode() {
            Object error = json().get("error");
            return error instanceof Map<?, ?> map ? (String) ((Map<String, Object>) map).get("code") : null;
        }

        String header(String name) {
            return headers.entrySet().stream().filter(e -> e.getKey().equalsIgnoreCase(name))
                    .map(e -> e.getValue().get(0)).findFirst().orElse(null);
        }
    }
}
