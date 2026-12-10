package com.payops.notification.domain;

import com.payops.shared.domain.DomainException;

import java.net.URI;
import java.net.URISyntaxException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * A tenant's HTTPS endpoint for outbound event webhooks. The signing secret is shown at creation and
 * rotation only, and stored encrypted.
 */
public record WebhookEndpoint(Long id, UUID publicId, long organizationId, String url, String description,
                              List<String> eventTypes, String secret, boolean active, Instant createdAt,
                              Instant updatedAt) {

    public static final int MAX_PER_ORGANIZATION = 10;
    public static final int MAX_ATTEMPTS = 8;
    private static final String SECRET_PREFIX = "whsec_";
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Duration[] BACKOFF = {
            Duration.ofMinutes(1), Duration.ofMinutes(5), Duration.ofMinutes(15), Duration.ofHours(1),
            Duration.ofHours(3), Duration.ofHours(6), Duration.ofHours(12), Duration.ofHours(24)};

    @Override
    public String toString() {
        return "WebhookEndpoint[" + publicId + ", " + url + "]";
    }

    public static String newSecret() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return SECRET_PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /** Delay before the next attempt after {@code attempts} failed attempts (1-based). */
    public static Duration backoffAfter(int attempts) {
        return BACKOFF[Math.min(Math.max(attempts, 1), BACKOFF.length) - 1];
    }

    public boolean subscribes(String eventType) {
        return eventTypes.contains(eventType);
    }

    public static String validateUrl(String value, boolean allowInsecure) {
        if (value == null || value.isBlank() || value.length() > 500) {
            throw invalid("Enter an https:// URL of at most 500 characters");
        }
        String url = value.trim();
        try {
            URI uri = new URI(url);
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
            boolean schemeOk = scheme.equals("https") || (allowInsecure && scheme.equals("http"));
            if (!schemeOk || uri.getHost() == null || uri.getUserInfo() != null || uri.getFragment() != null) {
                throw invalid("Enter an absolute https:// URL without credentials or fragment");
            }
        } catch (URISyntaxException e) {
            throw invalid("Enter a valid URL");
        }
        return url;
    }

    public static List<String> validateEventTypes(List<String> requested) {
        if (requested == null || requested.isEmpty()) {
            throw invalid("Choose at least one event type");
        }
        Set<String> result = new LinkedHashSet<>();
        for (String type : requested) {
            if (MerchantEventType.fromWire(type).isEmpty()) {
                throw invalid("Unknown event type " + type);
            }
            result.add(type);
        }
        return List.copyOf(result);
    }

    private static DomainException invalid(String message) {
        return new DomainException("WEBHOOK_ENDPOINT_INVALID", message);
    }
}
