package com.payops.refund.adapter.input.web;

import com.payops.refund.application.port.input.RefundUseCase;
import com.payops.refund.domain.FourEyesRequiredException;
import com.payops.refund.domain.Refund;
import com.payops.refund.domain.RefundStatus;
import com.payops.shared.adapter.web.ApiError;
import com.payops.shared.adapter.web.ApiResponse;
import com.payops.shared.adapter.web.AuthenticatedUser;
import com.payops.shared.adapter.web.ClientInfo;
import com.payops.shared.adapter.web.CorrelationIdFilter;
import com.payops.shared.adapter.web.PageResponse;
import com.payops.shared.application.RequestContext;
import com.payops.shared.domain.PageQuery;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.ExceptionHandler;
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
import java.util.List;

/** Maker-checker refunds. Amounts are decimals in the payment currency. */
@Tag(name = "Refunds")
@Validated
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
class RefundController {

    private final RefundUseCase refunds;

    @PostMapping("/payments/{reference}/refunds")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('REFUND_REQUEST')")
    ApiResponse<RefundResponse> request(@AuthenticationPrincipal AuthenticatedUser user,
                                        @PathVariable String reference,
                                        @Valid @RequestBody RefundRequest request, HttpServletRequest http) {
        return ApiResponse.ok(RefundResponse.of(refunds.request(user.actor(), reference,
                new RefundUseCase.RequestCommand(request.amount(), request.currency(), request.reason()),
                context(http))));
    }

    @GetMapping("/payments/{reference}/refunds")
    @PreAuthorize("hasAuthority('PAYMENT_READ')")
    ApiResponse<List<RefundResponse>> forPayment(@AuthenticationPrincipal AuthenticatedUser user,
                                                 @PathVariable String reference) {
        return ApiResponse.ok(refunds.forPayment(user.organizationId(), reference).stream()
                .map(RefundResponse::of).toList());
    }

    @GetMapping("/refunds")
    @PreAuthorize("hasAuthority('PAYMENT_READ')")
    ApiResponse<PageResponse<RefundResponse>> search(@AuthenticationPrincipal AuthenticatedUser user,
                                                     @RequestParam(required = false) RefundStatus status,
                                                     @RequestParam(defaultValue = "0") @Min(0) int page,
                                                     @RequestParam(defaultValue = "25") @Min(1) @Max(100) int size) {
        return ApiResponse.ok(PageResponse.from(refunds.search(user.organizationId(), status,
                PageQuery.of(page, size)), RefundResponse::of));
    }

    @PostMapping("/refunds/{id}/approve")
    @PreAuthorize("hasAuthority('REFUND_APPROVE')")
    ApiResponse<RefundResponse> approve(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable long id,
                                        HttpServletRequest http) {
        return ApiResponse.ok(RefundResponse.of(refunds.approve(user.actor(), id, context(http))));
    }

    @PostMapping("/refunds/{id}/reject")
    @PreAuthorize("hasAuthority('REFUND_APPROVE')")
    ApiResponse<RefundResponse> reject(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable long id,
                                       @Valid @RequestBody(required = false) RejectRequest request,
                                       HttpServletRequest http) {
        return ApiResponse.ok(RefundResponse.of(refunds.reject(user.actor(), id,
                request == null ? null : request.reason(), context(http))));
    }

    /** Four-eyes violations are an authorisation failure, not a validation error. */
    @ExceptionHandler(FourEyesRequiredException.class)
    ResponseEntity<ApiResponse<Void>> fourEyes(FourEyesRequiredException ex) {
        return ResponseEntity.status(HttpStatus.FORBIDDEN).body(ApiResponse.fail(new ApiError(ex.code(),
                ex.getMessage(), null, MDC.get(CorrelationIdFilter.MDC_KEY))));
    }

    private static RequestContext context(HttpServletRequest request) {
        ClientInfo info = ClientInfo.from(request);
        return new RequestContext(info.ipAddress(), info.userAgent());
    }

    record RefundRequest(@NotNull @DecimalMin(value = "0", inclusive = false) BigDecimal amount,
                         @Size(min = 3, max = 3) String currency, @Size(max = 500) String reason) {
    }

    record RejectRequest(@Size(max = 500) String reason) {
    }

    /** {@code requestedByEmail} is "provider" for refunds the provider reported without a request. */
    record RefundResponse(long id, String paymentReference, BigDecimal amount, String currency, String reason,
                          RefundStatus status, Long requestedBy, String requestedByEmail, Long approvedBy,
                          String approvedByEmail, Instant decidedAt, String externalRefundId, String failureReason,
                          String processingNote, Instant createdAt, Instant updatedAt, long version) {

        static RefundResponse of(Refund r) {
            return new RefundResponse(r.id(), r.paymentReference(), r.amount(), r.currency(), r.reason(), r.status(),
                    r.requestedBy(), r.requestedByEmail(), r.approvedBy(), r.approvedByEmail(), r.decidedAt(),
                    r.externalRefundId(), r.failureReason(), r.processingNote(), r.createdAt(), r.updatedAt(),
                    r.version());
        }
    }
}
