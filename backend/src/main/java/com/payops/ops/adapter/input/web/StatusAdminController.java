package com.payops.ops.adapter.input.web;

import com.payops.ops.application.port.input.StatusAdminUseCase;
import com.payops.ops.domain.ComponentOverride;
import com.payops.ops.domain.ComponentStatus;
import com.payops.ops.domain.NotPlatformOperatorException;
import com.payops.ops.domain.PlatformStatus;
import com.payops.ops.domain.StatusComponent;
import com.payops.ops.domain.StatusIncident;
import com.payops.ops.domain.StatusIncidentKind;
import com.payops.ops.domain.StatusIncidentState;
import com.payops.ops.domain.StatusUpdate;
import com.payops.shared.adapter.web.ApiError;
import com.payops.shared.adapter.web.ApiResponse;
import com.payops.shared.adapter.web.AuthenticatedUser;
import com.payops.shared.adapter.web.ClientInfo;
import com.payops.shared.adapter.web.CorrelationIdFilter;
import com.payops.shared.application.RequestContext;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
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
import java.util.Set;
import java.util.UUID;

/**
 * Status-page management (OPS_MANAGE, and the caller's organisation must be the platform
 * operator; the service enforces the latter and this controller turns it into 403).
 */
@Tag(name = "Operations")
@Validated
@RestController
@RequestMapping("/api/v1/ops")
@PreAuthorize("hasAuthority('OPS_MANAGE')")
@RequiredArgsConstructor
class StatusAdminController {

    private final StatusAdminUseCase admin;

    @GetMapping("/capabilities")
    ApiResponse<Capabilities> capabilities(@AuthenticationPrincipal AuthenticatedUser user) {
        return ApiResponse.ok(new Capabilities(admin.isPlatformOperator(user.actor()), true));
    }

    @GetMapping("/status/components")
    ApiResponse<List<ComponentResponse>> components(@AuthenticationPrincipal AuthenticatedUser user) {
        PlatformStatus status = admin.liveStatus(user.actor());
        return ApiResponse.ok(status.components().stream().map(ComponentResponse::of).toList());
    }

    @GetMapping("/status/incidents")
    ApiResponse<List<IncidentResponse>> list(@AuthenticationPrincipal AuthenticatedUser user,
                                             @RequestParam(defaultValue = "true") boolean includeClosed) {
        return ApiResponse.ok(admin.list(user.actor(), includeClosed).stream().map(IncidentResponse::of).toList());
    }

    @PostMapping("/status/incidents")
    @ResponseStatus(HttpStatus.CREATED)
    ApiResponse<IncidentResponse> create(@AuthenticationPrincipal AuthenticatedUser user,
                                         @Valid @RequestBody CreateRequest r, HttpServletRequest http) {
        return ApiResponse.ok(IncidentResponse.of(admin.create(user.actor(), new StatusAdminUseCase.CreateCommand(
                r.kind(), r.state(), r.titleEn(), r.titleAr(), r.impact(), r.components(), r.scheduledStart(),
                r.scheduledEnd(), r.messageEn(), r.messageAr()), context(http))));
    }

    @PutMapping("/status/incidents/{id}")
    ApiResponse<IncidentResponse> edit(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID id,
                                       @Valid @RequestBody EditRequest r, HttpServletRequest http) {
        return ApiResponse.ok(IncidentResponse.of(admin.edit(user.actor(), id, new StatusAdminUseCase.EditCommand(
                r.titleEn(), r.titleAr(), r.impact(), r.components(), r.scheduledStart(), r.scheduledEnd()),
                context(http))));
    }

    @PostMapping("/status/incidents/{id}/updates")
    ApiResponse<IncidentResponse> update(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID id,
                                         @Valid @RequestBody UpdateRequest r, HttpServletRequest http) {
        return ApiResponse.ok(IncidentResponse.of(admin.postUpdate(user.actor(), id,
                new StatusAdminUseCase.UpdateCommand(r.state(), r.messageEn(), r.messageAr()), context(http))));
    }

    @PostMapping("/status/incidents/{id}/resolve")
    ApiResponse<IncidentResponse> resolve(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID id,
                                          @Valid @RequestBody MessageRequest r, HttpServletRequest http) {
        return ApiResponse.ok(IncidentResponse.of(admin.resolve(user.actor(), id, r.messageEn(), r.messageAr(),
                context(http))));
    }

    @PutMapping("/status/overrides/{component}")
    ApiResponse<OverrideResponse> setOverride(@AuthenticationPrincipal AuthenticatedUser user,
                                              @PathVariable StatusComponent component,
                                              @Valid @RequestBody OverrideRequest r, HttpServletRequest http) {
        return ApiResponse.ok(OverrideResponse.of(admin.setOverride(user.actor(), component,
                new StatusAdminUseCase.OverrideCommand(r.status(), r.reasonEn(), r.reasonAr(), r.expiresAt()),
                context(http))));
    }

    @DeleteMapping("/status/overrides/{component}")
    ApiResponse<Void> clearOverride(@AuthenticationPrincipal AuthenticatedUser user,
                                    @PathVariable StatusComponent component, HttpServletRequest http) {
        admin.clearOverride(user.actor(), component, context(http));
        return ApiResponse.ok(null);
    }

    @ExceptionHandler(NotPlatformOperatorException.class)
    ResponseEntity<ApiResponse<Void>> notOperator(NotPlatformOperatorException ex) {
        return ResponseEntity.status(HttpStatus.FORBIDDEN).body(ApiResponse.fail(
                new ApiError(ex.code(), ex.getMessage(), null, MDC.get(CorrelationIdFilter.MDC_KEY))));
    }

    private static RequestContext context(HttpServletRequest request) {
        ClientInfo info = ClientInfo.from(request);
        return new RequestContext(info.ipAddress(), info.userAgent());
    }

    // ------------------------------------------------------------------ requests

    record CreateRequest(@NotNull StatusIncidentKind kind, StatusIncidentState state,
                         @NotNull @Size(max = 200) String titleEn, @Size(max = 200) String titleAr,
                         ComponentStatus impact, @NotNull @Size(min = 1, max = 6) Set<StatusComponent> components,
                         Instant scheduledStart, Instant scheduledEnd,
                         @NotNull @Size(max = 4000) String messageEn, @Size(max = 4000) String messageAr) {
    }

    record EditRequest(@Size(max = 200) String titleEn, @Size(max = 200) String titleAr, ComponentStatus impact,
                       @Size(min = 1, max = 6) Set<StatusComponent> components, Instant scheduledStart,
                       Instant scheduledEnd) {
    }

    record UpdateRequest(StatusIncidentState state, @NotNull @Size(max = 4000) String messageEn,
                         @Size(max = 4000) String messageAr) {
    }

    record MessageRequest(@NotNull @Size(max = 4000) String messageEn, @Size(max = 4000) String messageAr) {
    }

    record OverrideRequest(@NotNull ComponentStatus status, @NotNull @Size(max = 500) String reasonEn,
                           @Size(max = 500) String reasonAr, Instant expiresAt) {
    }

    // ------------------------------------------------------------------ responses

    record Capabilities(boolean statusManagement, boolean evidenceExport) {
    }

    record ComponentResponse(String id, String status, String probeStatus, String probeDetail, boolean maintenance,
                             OverrideResponse override) {

        static ComponentResponse of(PlatformStatus.ComponentState c) {
            return new ComponentResponse(c.component().name(), c.status().name(), c.probeStatus().name(),
                    c.probeDetail(), c.maintenance(), c.override() == null ? null : OverrideResponse.of(c.override()));
        }
    }

    record OverrideResponse(String component, String status, String reasonEn, String reasonAr, Instant expiresAt,
                            Instant setAt) {

        static OverrideResponse of(ComponentOverride o) {
            return new OverrideResponse(o.component().name(), o.status().name(), o.reasonEn(), o.reasonAr(),
                    o.expiresAt(), o.setAt());
        }
    }

    record IncidentResponse(UUID id, String kind, String state, String impact, String titleEn, String titleAr,
                            List<String> components, Instant scheduledStart, Instant scheduledEnd, Instant startedAt,
                            Instant resolvedAt, Instant createdAt, Instant updatedAt, List<UpdateResponse> updates) {

        static IncidentResponse of(StatusIncident i) {
            return new IncidentResponse(i.publicId(), i.kind().name(), i.state().name(), i.impact().name(), i.titleEn(),
                    i.titleAr(), i.components().stream().map(Enum::name).toList(), i.scheduledStart(),
                    i.scheduledEnd(), i.startedAt(), i.resolvedAt(), i.createdAt(), i.updatedAt(),
                    i.updates().stream().map(UpdateResponse::of).toList());
        }
    }

    record UpdateResponse(long id, String state, String bodyEn, String bodyAr, Instant createdAt) {

        static UpdateResponse of(StatusUpdate u) {
            return new UpdateResponse(u.id() == null ? 0 : u.id(), u.state().name(), u.bodyEn(), u.bodyAr(),
                    u.createdAt());
        }
    }
}
