package com.payops.kyc.application.port.input;

import java.util.Optional;
import java.util.UUID;

public interface KycWebhookUseCase {

    Optional<Long> organizationFor(UUID endpointId);

    enum Outcome { APPLIED, DUPLICATE, IGNORED, REJECTED }

    /** Verifies the signature, then applies the vendor's verdict. REJECTED means the signature failed. */
    Outcome receive(UUID endpointId, byte[] body, String signature);

    /**
     * Sumsub's native webhook: verifies X-Payload-Digest against the endpoint secret, then maps
     * applicantReviewed / applicantPending events (by externalUserId) to a verdict.
     */
    Outcome receiveSumsub(UUID endpointId, byte[] body, String digest, String algorithm);
}
