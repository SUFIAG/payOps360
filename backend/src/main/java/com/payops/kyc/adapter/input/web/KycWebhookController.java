package com.payops.kyc.adapter.input.web;

import com.payops.kyc.application.port.input.KycWebhookUseCase;
import com.payops.kyc.domain.KycWebhookSignature;
import com.payops.kyc.domain.SumsubWebhook;
import com.payops.shared.adapter.persistence.TenantScope;
import com.payops.shared.adapter.web.ApiError;
import com.payops.shared.adapter.web.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BiFunction;

/**
 * KYC vendor callback. Public path under /api/v1/webhooks/ (no session; rate-limited per endpoint),
 * authenticated by HMAC signature. Runs in the endpoint tenant's data scope once that is known.
 */
@Tag(name = "KYC webhooks")
@RestController
@RequiredArgsConstructor
class KycWebhookController {

    private static final int MAX_BYTES = 64 * 1024;

    private final KycWebhookUseCase webhooks;

    @PostMapping("/api/v1/webhooks/kyc/{endpointId}")
    ResponseEntity<ApiResponse<Map<String, Object>>> receive(@PathVariable String endpointId,
                                                             HttpServletRequest request) throws IOException {
        String signature = request.getHeader(KycWebhookSignature.HEADER);
        return handle(endpointId, request, (endpoint, body) -> webhooks.receive(endpoint, body, signature));
    }

    /** Sumsub's native format and signature (X-Payload-Digest), so no middleware is needed. */
    @PostMapping("/api/v1/webhooks/kyc/{endpointId}/sumsub")
    ResponseEntity<ApiResponse<Map<String, Object>>> receiveSumsub(@PathVariable String endpointId,
                                                                   HttpServletRequest request) throws IOException {
        String digest = request.getHeader(SumsubWebhook.DIGEST_HEADER);
        String algorithm = request.getHeader(SumsubWebhook.ALG_HEADER);
        return handle(endpointId, request, (endpoint, body) -> webhooks.receiveSumsub(endpoint, body, digest, algorithm));
    }

    private ResponseEntity<ApiResponse<Map<String, Object>>> handle(
            String endpointId, HttpServletRequest request,
            BiFunction<UUID, byte[], KycWebhookUseCase.Outcome> receiver) throws IOException {
        byte[] body = request.getInputStream().readNBytes(MAX_BYTES + 1);
        if (body.length > MAX_BYTES) {
            return ResponseEntity.status(HttpStatus.PAYLOAD_TOO_LARGE)
                    .body(ApiResponse.fail(new ApiError("PAYLOAD_TOO_LARGE", "Webhook payload too large", null, null)));
        }
        UUID endpoint;
        try {
            endpoint = UUID.fromString(endpointId);
        } catch (IllegalArgumentException e) {
            endpoint = null;
        }
        Optional<Long> organization = webhooks.organizationFor(endpoint);
        KycWebhookUseCase.Outcome outcome;
        try {
            organization.ifPresent(TenantScope::tenant);
            outcome = receiver.apply(endpoint, body);
        } finally {
            TenantScope.system();
        }
        if (outcome == KycWebhookUseCase.Outcome.REJECTED) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(ApiResponse.fail(new ApiError("UNAUTHORIZED", "Webhook rejected", null, null)));
        }
        return ResponseEntity.ok(ApiResponse.ok(Map.of("received", true, "status", outcome.name())));
    }
}
