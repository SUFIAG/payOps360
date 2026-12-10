package com.payops.identity.adapter.output.oidc;

import com.payops.identity.application.port.output.OidcProvider;
import com.payops.identity.application.service.SsoSettings;
import com.payops.identity.domain.IdentityProviderUnavailableException;
import com.payops.identity.domain.SsoConfiguration;
import com.payops.identity.domain.SsoLoginException;
import com.payops.shared.domain.DomainException;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.IncorrectClaimException;
import io.jsonwebtoken.JwsHeader;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.LocatorAdapter;
import io.jsonwebtoken.MissingClaimException;
import io.jsonwebtoken.PrematureJwtException;
import io.jsonwebtoken.security.Jwk;
import io.jsonwebtoken.security.JwkSet;
import io.jsonwebtoken.security.Jwks;
import io.jsonwebtoken.security.PublicJwk;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.Key;
import java.security.MessageDigest;
import java.security.interfaces.ECPublicKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * OpenID Connect over the JDK HTTP client, ID tokens verified with jjwt.
 *
 * <ul>
 *     <li>Discovery documents and JWKS are cached for one hour. A token signed with a key id
 *         that is not in the cached JWKS triggers one fresh JWKS fetch (key rotation).</li>
 *     <li>Only RS256 and ES256 signatures are accepted; unsigned tokens never are.</li>
 *     <li>Issuer, audience, expiry and issue time (60 s skew) and the nonce are checked; with
 *         several audiences the {@code azp} claim must name this client.</li>
 *     <li>Endpoints must be https (http on loopback only in dev/test). Redirects are not
 *         followed, responses are capped at 1 MiB, and secrets are never logged.</li>
 * </ul>
 */
@Slf4j
@Component
class HttpOidcProvider implements OidcProvider {

    static final Duration CACHE_TTL = Duration.ofHours(1);
    static final long CLOCK_SKEW_SECONDS = 60;
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(10);
    private static final int MAX_RESPONSE_BYTES = 1024 * 1024;
    private static final Set<String> ALGORITHMS = Set.of("RS256", "ES256");

    private final HttpClient http;
    private final ObjectMapper json;
    private final Clock clock;
    private final boolean allowInsecureLocalhost;
    private final Map<String, Cached<Discovery>> discoveries = new ConcurrentHashMap<>();
    private final Map<String, Cached<List<KeyEntry>>> keySets = new ConcurrentHashMap<>();

    @Autowired
    HttpOidcProvider(ObjectMapper json, Clock clock, SsoSettings settings) {
        this(HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
                .followRedirects(HttpClient.Redirect.NEVER).build(), json, clock, settings.allowInsecureLocalhost());
    }

    HttpOidcProvider(HttpClient http, ObjectMapper json, Clock clock, boolean allowInsecureLocalhost) {
        this.http = http;
        this.json = json;
        this.clock = clock;
        this.allowInsecureLocalhost = allowInsecureLocalhost;
    }

    // ---------------------------------------------------------------- discovery

    @Override
    public Discovery discover(String issuer) {
        Instant now = clock.instant();
        Cached<Discovery> cached = discoveries.get(issuer);
        if (cached != null && cached.fresh(now)) {
            return cached.value();
        }
        String base = issuer.endsWith("/") ? issuer.substring(0, issuer.length() - 1) : issuer;
        Map<String, Object> doc;
        try {
            doc = getJson(secure(base + "/.well-known/openid-configuration"));
        } catch (DomainException e) {
            throw e;
        } catch (RuntimeException | IOException e) {
            throw new IdentityProviderUnavailableException("discovery document could not be fetched");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IdentityProviderUnavailableException("interrupted");
        }
        if (!issuer.equals(doc.get("issuer"))) {
            throw new IdentityProviderUnavailableException("the discovery document names a different issuer");
        }
        Discovery discovery = new Discovery(issuer, secure(string(doc, "authorization_endpoint")),
                secure(string(doc, "token_endpoint")), secure(string(doc, "jwks_uri")));
        discoveries.put(issuer, new Cached<>(discovery, now));
        return discovery;
    }

    // ----------------------------------------------------------- code exchange

    @Override
    public String exchangeCode(Discovery discovery, String clientId, String clientSecret, String code,
                               String codeVerifier, String redirectUri) {
        String form = form(Map.of(
                "grant_type", "authorization_code",
                "code", code,
                "redirect_uri", redirectUri,
                "client_id", clientId,
                "client_secret", clientSecret,
                "code_verifier", codeVerifier));
        HttpRequest request = HttpRequest.newBuilder(URI.create(discovery.tokenEndpoint()))
                .timeout(REQUEST_TIMEOUT)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(form))
                .build();
        try {
            HttpResponse<InputStream> response = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
            String body = read(response.body());
            if (response.statusCode() != 200) {
                log.warn("OIDC token endpoint {} answered HTTP {}", discovery.tokenEndpoint(), response.statusCode());
                throw new SsoLoginException("TOKEN_EXCHANGE_FAILED");
            }
            Object idToken = parse(body).get("id_token");
            if (!(idToken instanceof String token) || token.isBlank()) {
                throw new SsoLoginException("ID_TOKEN_MISSING");
            }
            return token;
        } catch (SsoLoginException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            throw new SsoLoginException("TOKEN_EXCHANGE_FAILED");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new SsoLoginException("TOKEN_EXCHANGE_FAILED");
        }
    }

    // ---------------------------------------------------------- ID token check

    @Override
    public IdTokenClaims verifyIdToken(Discovery discovery, String idToken, String clientId, String expectedNonce) {
        Instant now = clock.instant();
        Claims claims;
        try {
            claims = Jwts.parser()
                    .keyLocator(new JwksLocator(discovery.jwksUri()))
                    .requireIssuer(discovery.issuer())
                    .requireAudience(clientId)
                    .clockSkewSeconds(CLOCK_SKEW_SECONDS)
                    .clock(() -> Date.from(clock.instant()))
                    .build()
                    .parseSignedClaims(idToken)
                    .getPayload();
        } catch (SsoLoginException e) {
            throw e;
        } catch (ExpiredJwtException e) {
            throw new SsoLoginException("TOKEN_EXPIRED");
        } catch (PrematureJwtException e) {
            throw new SsoLoginException("TOKEN_NOT_YET_VALID");
        } catch (IncorrectClaimException | MissingClaimException e) {
            String claim = e instanceof IncorrectClaimException ice ? ice.getClaimName()
                    : ((MissingClaimException) e).getClaimName();
            throw new SsoLoginException(switch (claim) {
                case Claims.ISSUER -> "WRONG_ISSUER";
                case Claims.AUDIENCE -> "WRONG_AUDIENCE";
                default -> "INVALID_CLAIM";
            });
        } catch (io.jsonwebtoken.security.SignatureException e) {
            throw new SsoLoginException("BAD_SIGNATURE");
        } catch (JwtException | IllegalArgumentException e) {
            if (e.getCause() instanceof SsoLoginException sso) {
                throw sso;
            }
            throw new SsoLoginException("INVALID_ID_TOKEN");
        }

        if (claims.getExpiration() == null) {
            throw new SsoLoginException("TOKEN_EXPIRY_MISSING");
        }
        Date issuedAt = claims.getIssuedAt();
        if (issuedAt == null || issuedAt.toInstant().isAfter(now.plusSeconds(CLOCK_SKEW_SECONDS))) {
            throw new SsoLoginException("TOKEN_ISSUED_AT_INVALID");
        }
        Set<String> audience = claims.getAudience();
        String azp = claims.get("azp", String.class);
        if (audience != null && audience.size() > 1 && !clientId.equals(azp)) {
            throw new SsoLoginException("WRONG_AUDIENCE");
        }
        Object nonce = claims.get("nonce");
        if (!(nonce instanceof String n) || !MessageDigest.isEqual(n.getBytes(StandardCharsets.UTF_8),
                expectedNonce.getBytes(StandardCharsets.UTF_8))) {
            throw new SsoLoginException("NONCE_MISMATCH");
        }
        return new IdTokenClaims(claims.getSubject(), stringClaim(claims, "email"),
                booleanClaim(claims.get("email_verified")), stringClaim(claims, "name"),
                stringClaim(claims, "given_name"), stringClaim(claims, "family_name"));
    }

    /** Finds the verification key for the token's {@code kid}, refetching the JWKS once on a miss. */
    private final class JwksLocator extends LocatorAdapter<Key> {

        private final String jwksUri;

        JwksLocator(String jwksUri) {
            this.jwksUri = jwksUri;
        }

        @Override
        protected Key locate(JwsHeader header) {
            String alg = header.getAlgorithm();
            if (alg == null || !ALGORITHMS.contains(alg)) {
                throw new SsoLoginException("UNSUPPORTED_ALGORITHM");
            }
            Key key = select(keys(jwksUri, false), alg, header.getKeyId());
            if (key == null) {
                key = select(keys(jwksUri, true), alg, header.getKeyId());
            }
            if (key == null) {
                throw new SsoLoginException("UNKNOWN_KEY");
            }
            return key;
        }
    }

    private static Key select(List<KeyEntry> keys, String alg, String kid) {
        boolean rsa = alg.startsWith("RS");
        List<KeyEntry> candidates = keys.stream()
                .filter(k -> rsa ? k.key() instanceof RSAPublicKey : k.key() instanceof ECPublicKey)
                .filter(k -> k.alg() == null || k.alg().equals(alg))
                .filter(k -> kid == null || kid.equals(k.kid()))
                .toList();
        return candidates.size() == 1 ? candidates.get(0).key() : null;
    }

    private List<KeyEntry> keys(String jwksUri, boolean forceRefresh) {
        Instant now = clock.instant();
        Cached<List<KeyEntry>> cached = keySets.get(jwksUri);
        if (!forceRefresh && cached != null && cached.fresh(now)) {
            return cached.value();
        }
        List<KeyEntry> keys = new ArrayList<>();
        try {
            HttpResponse<InputStream> response = http.send(HttpRequest.newBuilder(URI.create(jwksUri))
                    .timeout(REQUEST_TIMEOUT).header("Accept", "application/json").GET().build(),
                    HttpResponse.BodyHandlers.ofInputStream());
            String body = read(response.body());
            if (response.statusCode() != 200) {
                throw new SsoLoginException("JWKS_UNAVAILABLE");
            }
            JwkSet set = Jwks.setParser().ignoreUnsupported(true).build().parse(body);
            for (Jwk<?> jwk : set.getKeys()) {
                if (jwk instanceof PublicJwk<?> pub && !"enc".equals(jwk.get("use"))) {
                    keys.add(new KeyEntry(jwk.getId(), jwk.getAlgorithm(), pub.toKey()));
                }
            }
        } catch (SsoLoginException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            throw new SsoLoginException("JWKS_UNAVAILABLE");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new SsoLoginException("JWKS_UNAVAILABLE");
        }
        List<KeyEntry> result = List.copyOf(keys);
        keySets.put(jwksUri, new Cached<>(result, now));
        return result;
    }

    // ------------------------------------------------------------------ helpers

    private Map<String, Object> getJson(String url) throws IOException, InterruptedException {
        HttpResponse<InputStream> response = http.send(HttpRequest.newBuilder(URI.create(url))
                .timeout(REQUEST_TIMEOUT).header("Accept", "application/json").GET().build(),
                HttpResponse.BodyHandlers.ofInputStream());
        String body = read(response.body());
        if (response.statusCode() != 200) {
            throw new IdentityProviderUnavailableException("HTTP " + response.statusCode() + " from " + url);
        }
        return parse(body);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> parse(String body) {
        Object parsed = json.readValue(body, Object.class);
        if (!(parsed instanceof Map<?, ?> map)) {
            throw new IllegalArgumentException("JSON object expected");
        }
        return (Map<String, Object>) map;
    }

    private static String read(InputStream in) throws IOException {
        try (in) {
            byte[] bytes = in.readNBytes(MAX_RESPONSE_BYTES + 1);
            if (bytes.length > MAX_RESPONSE_BYTES) {
                throw new IOException("Response too large");
            }
            return new String(bytes, StandardCharsets.UTF_8);
        }
    }

    private String secure(String url) {
        return SsoConfiguration.requireSecureUrl(url, allowInsecureLocalhost, "SSO_PROVIDER_UNAVAILABLE");
    }

    private static String string(Map<String, Object> doc, String field) {
        Object value = doc.get(field);
        if (!(value instanceof String s) || s.isBlank()) {
            throw new IdentityProviderUnavailableException("the discovery document has no " + field);
        }
        return s;
    }

    private static String stringClaim(Claims claims, String name) {
        Object value = claims.get(name);
        return value instanceof String s && !s.isBlank() ? s : null;
    }

    /** Some providers send {@code email_verified} as the string "true"/"false". */
    static Boolean booleanClaim(Object value) {
        if (value instanceof Boolean b) {
            return b;
        }
        if (value instanceof String s && (s.equalsIgnoreCase("true") || s.equalsIgnoreCase("false"))) {
            return Boolean.parseBoolean(s);
        }
        return null;
    }

    private static String form(Map<String, String> fields) {
        Map<String, String> ordered = new LinkedHashMap<>(fields);
        StringBuilder sb = new StringBuilder();
        ordered.forEach((k, v) -> {
            if (!sb.isEmpty()) {
                sb.append('&');
            }
            sb.append(URLEncoder.encode(k, StandardCharsets.UTF_8)).append('=')
                    .append(URLEncoder.encode(v, StandardCharsets.UTF_8));
        });
        return sb.toString();
    }

    private record KeyEntry(String kid, String alg, Key key) {
    }

    private record Cached<T>(T value, Instant fetchedAt) {
        boolean fresh(Instant now) {
            return fetchedAt.plus(CACHE_TTL).isAfter(now);
        }
    }
}
