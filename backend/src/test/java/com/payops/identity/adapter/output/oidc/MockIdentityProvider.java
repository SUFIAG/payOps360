package com.payops.identity.adapter.output.oidc;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.jsonwebtoken.JwtBuilder;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Jwks;
import io.jsonwebtoken.security.PublicJwk;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.PublicKey;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/**
 * A tiny OpenID Connect provider on the JDK HTTP server: discovery document, JWKS and token
 * endpoint. Signs ID tokens with locally generated RSA keys. Test-only.
 */
public final class MockIdentityProvider implements AutoCloseable {

    public static final String CLIENT_ID = "payops-client";
    public static final String CLIENT_SECRET = "s3cret-value";

    private final HttpServer server;
    private final List<String> publishedJwks = new ArrayList<>();
    private final AtomicInteger jwksFetches = new AtomicInteger();
    private volatile String nextIdToken;
    private volatile String lastTokenRequest;
    private volatile String discoveryIssuerOverride;

    public final KeyPair key1 = Jwts.SIG.RS256.keyPair().build();
    public final KeyPair key2 = Jwts.SIG.RS256.keyPair().build();

    public MockIdentityProvider() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/.well-known/openid-configuration", ex -> respond(ex, 200, """
                {"issuer":"%s","authorization_endpoint":"%s/authorize","token_endpoint":"%s/token",
                 "jwks_uri":"%s/jwks","response_types_supported":["code"]}"""
                .formatted(discoveryIssuerOverride != null ? discoveryIssuerOverride : issuer(), issuer(), issuer(),
                        issuer())));
        server.createContext("/jwks", ex -> {
            jwksFetches.incrementAndGet();
            respond(ex, 200, "{\"keys\":[" + String.join(",", publishedJwks) + "]}");
        });
        server.createContext("/token", ex -> {
            lastTokenRequest = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            if (!lastTokenRequest.contains("client_secret=" + CLIENT_SECRET) || nextIdToken == null) {
                respond(ex, 400, "{\"error\":\"invalid_client\"}");
                return;
            }
            respond(ex, 200, "{\"access_token\":\"at\",\"token_type\":\"Bearer\",\"id_token\":\"" + nextIdToken + "\"}");
        });
        server.start();
        publish("k1", key1.getPublic());
    }

    public String issuer() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    /** Replaces the published key set with one key. */
    public void publish(String kid, PublicKey key) {
        PublicJwk<?> jwk = Jwks.builder().key(key).id(kid).build();
        publishedJwks.clear();
        publishedJwks.add(Jwks.json(jwk));
    }

    public void announceIssuer(String issuer) {
        this.discoveryIssuerOverride = issuer;
    }

    public void willIssue(String idToken) {
        this.nextIdToken = idToken;
    }

    public int jwksFetches() {
        return jwksFetches.get();
    }

    public String lastTokenRequest() {
        return lastTokenRequest;
    }

    /** A valid ID token for {@code email}, signed with key1 ("k1"), adjustable by {@code customizer}. */
    public String idToken(String email, String nonce, Instant now, Consumer<JwtBuilder> customizer) {
        JwtBuilder builder = Jwts.builder()
                .header().keyId("k1").and()
                .issuer(issuer())
                .audience().add(CLIENT_ID).and()
                .subject("subject-" + email)
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plusSeconds(300)))
                .claims(Map.of("nonce", nonce, "email", email, "email_verified", true, "name", "Test Person"))
                .signWith(key1.getPrivate(), Jwts.SIG.RS256);
        customizer.accept(builder);
        return builder.compact();
    }

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
