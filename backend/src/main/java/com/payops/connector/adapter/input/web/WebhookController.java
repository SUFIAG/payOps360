package com.payops.connector.adapter.input.web;

import com.payops.connector.adapter.config.ConnectorProperties;
import com.payops.connector.application.port.input.WebhookIntakeUseCase;
import com.payops.connector.domain.ConnectorType;
import com.payops.shared.adapter.persistence.TenantScope;
import com.payops.shared.adapter.web.ApiError;
import com.payops.shared.adapter.web.ApiResponse;
import com.payops.shared.adapter.web.ClientInfo;
import com.payops.shared.adapter.web.CorrelationIdFilter;
import com.payops.shared.application.RequestContext;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.io.InputStream;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Public webhook receiver. Authenticated by the provider's HMAC signature, not by a session.
 * The request starts in system data scope (see TenantScopeFilter) only to find the endpoint's
 * tenant; everything after that runs in that tenant's scope.
 */
@Tag(name = "Provider webhooks")
@RestController
@RequiredArgsConstructor
class WebhookController {

    private final WebhookIntakeUseCase intake;
    private final ConnectorProperties properties;

    @PostMapping("/api/v1/webhooks/{connector}/{endpointId}")
    ResponseEntity<ApiResponse<Map<String, Object>>> receive(@PathVariable String connector,
                                                             @PathVariable String endpointId,
                                                             HttpServletRequest request) throws IOException {
        byte[] body = readLimited(request.getInputStream(), properties.maxWebhookBytes());
        if (body == null) {
            return ResponseEntity.status(HttpStatus.PAYLOAD_TOO_LARGE).body(ApiResponse.fail(new ApiError(
                    "PAYLOAD_TOO_LARGE", "Webhook payload too large", null, MDC.get(CorrelationIdFilter.MDC_KEY))));
        }
        ConnectorType type = ConnectorType.fromPath(connector).orElse(null);
        UUID endpoint = parse(endpointId);
        String signature = type == ConnectorType.CHECKOUT ? request.getHeader("Cko-Signature")
                : type == ConnectorType.TAP ? request.getHeader("hashstring")
                : request.getHeader("Stripe-Signature");
        ClientInfo info = ClientInfo.from(request);
        RequestContext context = new RequestContext(info.ipAddress(), info.userAgent());

        Optional<Long> organization = intake.organizationFor(type, endpoint);
        WebhookIntakeUseCase.Outcome outcome;
        try {
            organization.ifPresent(TenantScope::tenant);
            outcome = intake.receive(type, endpoint, body, signature, context);
        } finally {
            TenantScope.system();
        }
        if (!outcome.accepted()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(ApiResponse.fail(new ApiError("UNAUTHORIZED",
                    "Webhook rejected", null, MDC.get(CorrelationIdFilter.MDC_KEY))));
        }
        return ResponseEntity.ok(ApiResponse.ok(Map.of("received", true, "status", outcome.status().name())));
    }

    /** The body, or null when it exceeds {@code max} bytes. */
    static byte[] readLimited(InputStream in, int max) throws IOException {
        byte[] data = in.readNBytes(max + 1);
        return data.length > max ? null : data;
    }

    private static UUID parse(String value) {
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
