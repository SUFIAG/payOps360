package com.payops.notification.adapter.input.web;

import com.payops.notification.application.port.input.WebhookEndpointUseCase;
import com.payops.notification.application.port.input.WebhookEndpointUseCase.DeliveryView;
import com.payops.notification.application.port.input.WebhookEndpointUseCase.EndpointCommand;
import com.payops.notification.application.port.input.WebhookEndpointUseCase.EndpointView;
import com.payops.notification.application.port.input.WebhookEndpointUseCase.EndpointWithSecret;
import com.payops.notification.application.port.input.WebhookEndpointUseCase.TestResult;
import com.payops.shared.adapter.web.ApiResponse;
import com.payops.shared.adapter.web.AuthenticatedUser;
import com.payops.shared.adapter.web.ClientInfo;
import com.payops.shared.application.RequestContext;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/** Outbound webhook endpoints for the merchant's own systems, and their delivery log. */
@Tag(name = "Developer")
@RestController
@RequestMapping("/api/v1/developer/webhooks")
@RequiredArgsConstructor
class WebhookEndpointController {

    private final WebhookEndpointUseCase webhooks;

    @GetMapping
    @PreAuthorize("hasAuthority('DEVELOPER_MANAGE')")
    ApiResponse<List<EndpointView>> list(@AuthenticationPrincipal AuthenticatedUser user) {
        return ApiResponse.ok(webhooks.list(user.organizationId()));
    }

    @GetMapping("/event-types")
    @PreAuthorize("hasAuthority('DEVELOPER_MANAGE')")
    ApiResponse<List<String>> eventTypes() {
        return ApiResponse.ok(webhooks.eventTypes());
    }

    @PostMapping
    @PreAuthorize("hasAuthority('DEVELOPER_MANAGE')")
    @ResponseStatus(HttpStatus.CREATED)
    ApiResponse<EndpointWithSecret> create(@AuthenticationPrincipal AuthenticatedUser user,
                                           @Valid @RequestBody EndpointRequest request, HttpServletRequest http) {
        return ApiResponse.ok(webhooks.create(user.actor(), request.command(), context(http)));
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('DEVELOPER_MANAGE')")
    ApiResponse<EndpointView> update(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID id,
                                     @Valid @RequestBody EndpointRequest request, HttpServletRequest http) {
        return ApiResponse.ok(webhooks.update(user.actor(), id, request.command(), context(http)));
    }

    @PostMapping("/{id}/rotate-secret")
    @PreAuthorize("hasAuthority('DEVELOPER_MANAGE')")
    ApiResponse<EndpointWithSecret> rotate(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID id,
                                           HttpServletRequest http) {
        return ApiResponse.ok(webhooks.rotateSecret(user.actor(), id, context(http)));
    }

    @PostMapping("/{id}/test")
    @PreAuthorize("hasAuthority('DEVELOPER_MANAGE')")
    ApiResponse<TestResult> test(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID id,
                                 HttpServletRequest http) {
        return ApiResponse.ok(webhooks.sendTest(user.actor(), id, context(http)));
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasAuthority('DEVELOPER_MANAGE')")
    ApiResponse<Boolean> delete(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID id, HttpServletRequest http) {
        webhooks.delete(user.actor(), id, context(http));
        return ApiResponse.ok(true);
    }

    @GetMapping("/{id}/deliveries")
    @PreAuthorize("hasAuthority('DEVELOPER_MANAGE')")
    ApiResponse<List<DeliveryView>> deliveries(@AuthenticationPrincipal AuthenticatedUser user,
                                               @PathVariable UUID id) {
        return ApiResponse.ok(webhooks.deliveries(user.organizationId(), id));
    }

    @PostMapping("/deliveries/{deliveryId}/retry")
    @PreAuthorize("hasAuthority('DEVELOPER_MANAGE')")
    ApiResponse<DeliveryView> retry(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID deliveryId,
                                    HttpServletRequest http) {
        return ApiResponse.ok(webhooks.retry(user.actor(), deliveryId, context(http)));
    }

    record EndpointRequest(@NotBlank @Size(max = 500) String url, @Size(max = 200) String description,
                           @NotEmpty @Size(max = 20) List<String> eventTypes, Boolean active) {
        EndpointCommand command() {
            return new EndpointCommand(url, description, eventTypes, active);
        }
    }

    private static RequestContext context(HttpServletRequest request) {
        ClientInfo info = ClientInfo.from(request);
        return new RequestContext(info.ipAddress(), info.userAgent());
    }
}
