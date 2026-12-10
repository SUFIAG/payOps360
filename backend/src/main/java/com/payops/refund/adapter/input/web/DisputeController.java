package com.payops.refund.adapter.input.web;

import com.payops.refund.application.port.input.DisputeUseCase;
import com.payops.refund.domain.Dispute;
import com.payops.refund.domain.DisputeStatus;
import com.payops.shared.adapter.web.ApiResponse;
import com.payops.shared.adapter.web.AuthenticatedUser;
import com.payops.shared.adapter.web.ClientInfo;
import com.payops.shared.adapter.web.PageResponse;
import com.payops.shared.application.RequestContext;
import com.payops.shared.domain.PageQuery;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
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
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.time.Instant;

/** Chargeback disputes. {@code openedBy} is a user id or "provider". */
@Tag(name = "Disputes")
@Validated
@RestController
@RequestMapping("/api/v1/disputes")
@RequiredArgsConstructor
class DisputeController {

    private final DisputeUseCase disputes;

    @GetMapping
    @PreAuthorize("hasAuthority('PAYMENT_READ')")
    ApiResponse<PageResponse<DisputeResponse>> search(@AuthenticationPrincipal AuthenticatedUser user,
                                                      @RequestParam(required = false) DisputeStatus status,
                                                      @RequestParam(defaultValue = "0") @Min(0) int page,
                                                      @RequestParam(defaultValue = "25") @Min(1) @Max(100) int size) {
        return ApiResponse.ok(PageResponse.from(disputes.search(user.organizationId(), status,
                PageQuery.of(page, size)), DisputeResponse::of));
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('PAYMENT_READ')")
    ApiResponse<DisputeResponse> get(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable long id) {
        return ApiResponse.ok(DisputeResponse.of(disputes.get(user.organizationId(), id)));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('DISPUTE_MANAGE')")
    ApiResponse<DisputeResponse> open(@AuthenticationPrincipal AuthenticatedUser user,
                                      @Valid @RequestBody OpenRequest request, HttpServletRequest http) {
        return ApiResponse.ok(DisputeResponse.of(disputes.open(user.actor(), new DisputeUseCase.OpenCommand(
                request.paymentReference(), request.reasonCode(), request.amount(), request.dueBy()),
                context(http))));
    }

    @PostMapping("/{id}/evidence")
    @PreAuthorize("hasAuthority('DISPUTE_MANAGE')")
    ApiResponse<DisputeResponse> evidence(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable long id,
                                          @Valid @RequestBody EvidenceRequest request, HttpServletRequest http) {
        return ApiResponse.ok(DisputeResponse.of(disputes.submitEvidence(user.actor(), id, request.note(),
                context(http))));
    }

    @PostMapping("/{id}/resolve")
    @PreAuthorize("hasAuthority('DISPUTE_MANAGE')")
    ApiResponse<DisputeResponse> resolve(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable long id,
                                         @Valid @RequestBody ResolveRequest request, HttpServletRequest http) {
        return ApiResponse.ok(DisputeResponse.of(disputes.resolve(user.actor(), id, request.outcome(),
                context(http))));
    }

    private static RequestContext context(HttpServletRequest request) {
        ClientInfo info = ClientInfo.from(request);
        return new RequestContext(info.ipAddress(), info.userAgent());
    }

    record OpenRequest(@NotBlank @Size(max = 40) String paymentReference, @NotBlank @Size(max = 100) String reasonCode,
                       @DecimalMin(value = "0", inclusive = false) BigDecimal amount, Instant dueBy) {
    }

    record EvidenceRequest(@NotBlank @Size(max = Dispute.MAX_EVIDENCE_NOTE) String note) {
    }

    /** WON, LOST or ACCEPTED. */
    record ResolveRequest(@NotNull DisputeStatus outcome) {
    }

    record DisputeResponse(long id, String paymentReference, String externalDisputeId, String reasonCode,
                           BigDecimal amount, String currency, DisputeStatus status, Instant dueBy,
                           String evidenceNote, String openedBy, String resolutionNote, Instant resolvedAt,
                           Instant createdAt, Instant updatedAt, long version) {

        static DisputeResponse of(Dispute d) {
            return new DisputeResponse(d.id(), d.paymentReference(), d.externalDisputeId(), d.reasonCode(),
                    d.amount(), d.currency(), d.status(), d.dueBy(), d.evidenceNote(), d.openedBy(),
                    d.resolutionNote(), d.resolvedAt(), d.createdAt(), d.updatedAt(), d.version());
        }
    }
}
