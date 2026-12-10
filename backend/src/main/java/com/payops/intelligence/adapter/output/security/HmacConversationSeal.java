package com.payops.intelligence.adapter.output.security;

import com.payops.intelligence.application.port.output.ConversationSealPort;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Base64;

/**
 * HMAC-SHA256 over (organisation, user, answer). The key is derived from the data-encryption
 * key with a fixed label, so it never equals a key used for anything else.
 */
@Component
class HmacConversationSeal implements ConversationSealPort {

    private static final String LABEL = "payops-copilot-turn-v1";
    private final SecretKeySpec key;

    HmacConversationSeal(@Value("${payops.security.data-encryption-key}") String dataKey) {
        if (dataKey == null || dataKey.isBlank()) {
            throw new IllegalStateException("payops.security.data-encryption-key must be set");
        }
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(Base64.getDecoder().decode(dataKey), "HmacSHA256"));
            this.key = new SecretKeySpec(mac.doFinal(LABEL.getBytes(StandardCharsets.UTF_8)), "HmacSHA256");
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Cannot derive the copilot seal key", e);
        }
    }

    @Override
    public String seal(long organizationId, long userId, String content) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(key);
            mac.update((organizationId + ":" + userId + ":").getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(mac.doFinal(content.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Cannot seal copilot answer", e);
        }
    }

    @Override
    public boolean verify(long organizationId, long userId, String content, String seal) {
        if (content == null || seal == null || seal.isBlank()) {
            return false;
        }
        return MessageDigest.isEqual(seal(organizationId, userId, content).getBytes(StandardCharsets.UTF_8),
                seal.getBytes(StandardCharsets.UTF_8));
    }
}
