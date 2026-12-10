package com.payops.connector.adapter.input.web;

import com.payops.connector.application.port.input.ConnectorAdminUseCase;
import com.payops.connector.application.port.input.ConnectorAdminUseCase.ConnectionView;
import com.payops.connector.domain.ConnectorEnvironment;
import com.payops.connector.domain.ConnectorType;
import com.payops.connector.domain.InboundEvent;
import com.payops.shared.adapter.web.ApiResponse;
import com.payops.shared.adapter.web.AuthenticatedUser;
import com.payops.shared.adapter.web.ClientInfo;
import com.payops.shared.application.RequestContext;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;

/** Provider connections (Stripe, Checkout.com). Secrets are write-only. */
@Tag(name = "Connectors")
@Validated
@RestController
@RequestMapping("/api/v1/connectors")
@PreAuthorize("hasAuthority('CONNECTOR_MANAGE')")
@RequiredArgsConstructor
class ConnectorController {

    private final ConnectorAdminUseCase connectors;

    @GetMapping
    ApiResponse<List<ConnectionView>> list(@AuthenticationPrincipal AuthenticatedUser user) {
        return ApiResponse.ok(connectors.list(user.actor()));
    }

    @GetMapping("/{id}")
    ApiResponse<ConnectionView> get(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable long id) {
        return ApiResponse.ok(connectors.get(user.actor(), id));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    ApiResponse<ConnectionView> create(@AuthenticationPrincipal AuthenticatedUser user,
                                       @Valid @RequestBody CreateRequest request, HttpServletRequest http) {
        return ApiResponse.ok(connectors.create(user.actor(), new ConnectorAdminUseCase.CreateCommand(
                request.providerCode(), request.connectorType(), request.environment(), request.webhookSecret(),
                request.apiKey(), request.settleOnCapture()), context(http)));
    }

    @PutMapping("/{id}")
    ApiResponse<ConnectionView> update(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable long id,
                                       @Valid @RequestBody UpdateRequest request, HttpServletRequest http) {
        return ApiResponse.ok(connectors.update(user.actor(), id, new ConnectorAdminUseCase.UpdateCommand(
                request.webhookSecret(), request.apiKey(), request.environment(), request.active(),
                request.settleOnCapture()), context(http)));
    }

    @DeleteMapping("/{id}")
    ApiResponse<ConnectionView> deactivate(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable long id,
                                           HttpServletRequest http) {
        return ApiResponse.ok(connectors.deactivate(user.actor(), id, context(http)));
    }

    @GetMapping("/{id}/events")
    ApiResponse<List<EventResponse>> events(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable long id,
                                            @RequestParam(defaultValue = "50") @Min(1) @Max(200) int limit) {
        return ApiResponse.ok(connectors.events(user.actor(), id, limit).stream().map(EventResponse::of).toList());
    }

    private static RequestContext context(HttpServletRequest request) {
        ClientInfo info = ClientInfo.from(request);
        return new RequestContext(info.ipAddress(), info.userAgent());
    }

    record CreateRequest(@NotBlank @Size(max = 60) String providerCode, @NotNull ConnectorType connectorType,
                         ConnectorEnvironment environment, @NotBlank @Size(max = 500) String webhookSecret,
                         @Size(max = 500) String apiKey, Boolean settleOnCapture) {
    }

    /** Null fields stay unchanged; an empty apiKey removes the stored key. */
    record UpdateRequest(@Size(max = 500) String webhookSecret, @Size(max = 500) String apiKey,
                         ConnectorEnvironment environment, Boolean active, Boolean settleOnCapture) {
    }

    record EventResponse(long id, String externalEventId, String eventType, String status, String detail,
                         String payloadSha256, Instant receivedAt) {

        static EventResponse of(InboundEvent e) {
            return new EventResponse(e.id(), e.externalEventId(), e.eventType(), e.status().name(), e.detail(),
                    e.payloadSha256(), e.receivedAt());
        }
    }
}
