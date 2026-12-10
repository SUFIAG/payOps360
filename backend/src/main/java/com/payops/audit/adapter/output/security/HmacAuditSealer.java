package com.payops.audit.adapter.output.security;

import com.payops.audit.application.port.output.AuditSealer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * HMAC-SHA256 audit seals.
 * <p>
 * Keys come from {@code payops.audit.hmac-keys} (env {@code AUDIT_HMAC_KEYS}): a comma-separated
 * list of {@code <keyId>:<base64 key>}, each key at least 256 bits. The first key seals new
 * entries; the others only verify older ones, which allows rotation without breaking the
 * chain. In AWS the value lives in the environment's Secrets Manager secret, encrypted with
 * the environment's KMS key, and is injected into the task at start (never in the database).
 */
@Component
class HmacAuditSealer implements AuditSealer {

    private static final String HMAC = "HmacSHA256";
    private static final Pattern KEY_ID = Pattern.compile("[A-Za-z0-9._-]{1,40}");
    /** Base64 of "dev-only-": every key published in application-dev.yml starts with it. */
    private static final String DEV_KEY_MARKER = "ZGV2LW9ubHkt";

    private final Map<String, SecretKeySpec> keys = new LinkedHashMap<>();
    private final String currentKeyId;

    HmacAuditSealer(@Value("${payops.audit.hmac-keys:}") String configured, Environment environment) {
        if (configured == null || configured.isBlank()) {
            throw new IllegalStateException("payops.audit.hmac-keys (AUDIT_HMAC_KEYS) must be set");
        }
        boolean devOrTest = environment.acceptsProfiles(Profiles.of("dev", "test"));
        for (String part : configured.split(",")) {
            String[] idAndKey = part.trim().split(":", 2);
            if (idAndKey.length != 2 || !KEY_ID.matcher(idAndKey[0]).matches()) {
                throw new IllegalStateException("AUDIT_HMAC_KEYS entries must look like <keyId>:<base64 key>");
            }
            if (idAndKey[1].startsWith(DEV_KEY_MARKER) && !devOrTest) {
                throw new IllegalStateException("The development audit key must not be used outside the dev profile");
            }
            byte[] raw = Base64.getDecoder().decode(idAndKey[1]);
            if (raw.length < 32) {
                throw new IllegalStateException("Audit HMAC key " + idAndKey[0] + " must be at least 256 bits");
            }
            if (keys.putIfAbsent(idAndKey[0], new SecretKeySpec(raw, HMAC)) != null) {
                throw new IllegalStateException("Duplicate audit HMAC key id " + idAndKey[0]);
            }
        }
        this.currentKeyId = keys.keySet().iterator().next();
    }

    @Override
    public Seal seal(String canonical) {
        return new Seal(CURRENT_ALGORITHM, currentKeyId, hmac(keys.get(currentKeyId), canonical));
    }

    @Override
    public boolean verify(String canonical, String algorithm, String keyId, String value) {
        if (value == null) {
            return false;
        }
        String expected;
        if (CURRENT_ALGORITHM.equals(algorithm)) {
            SecretKeySpec key = keyId == null ? null : keys.get(keyId);
            if (key == null) {
                return false;
            }
            expected = hmac(key, canonical);
        } else if (LEGACY_ALGORITHM.equals(algorithm)) {
            expected = sha256(canonical);
        } else {
            return false;
        }
        return MessageDigest.isEqual(expected.getBytes(StandardCharsets.US_ASCII),
                value.getBytes(StandardCharsets.US_ASCII));
    }

    private static String hmac(SecretKeySpec key, String canonical) {
        try {
            Mac mac = Mac.getInstance(HMAC);
            mac.init(key);
            return HexFormat.of().formatHex(mac.doFinal(canonical.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HMAC-SHA256 unavailable", e);
        }
    }

    private static String sha256(String canonical) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(canonical.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
