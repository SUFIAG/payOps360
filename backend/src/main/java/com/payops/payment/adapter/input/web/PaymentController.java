package com.payops.payment.adapter.input.web;

import com.payops.payment.application.port.input.PaymentCommandUseCase;
import com.payops.payment.application.port.input.PaymentQueryUseCase;
import com.payops.payment.application.port.input.PaymentView;
import com.payops.payment.domain.PaymentMethod;
import com.payops.payment.domain.PaymentSearchCriteria;
import com.payops.payment.domain.PaymentSort;
import com.payops.payment.domain.PaymentStatus;
import com.payops.payment.domain.RiskAssessment;
import com.payops.shared.adapter.web.ApiResponse;
import com.payops.shared.adapter.web.AuthenticatedUser;
import com.payops.shared.adapter.web.ClientInfo;
import com.payops.shared.adapter.web.CsvWriter;
import com.payops.shared.adapter.web.PageResponse;
import com.payops.shared.application.RequestContext;
import com.payops.shared.domain.PageQuery;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

@Tag(name = "Payments")
@Validated
@RestController
@RequestMapping("/api/v1/payments")
@RequiredArgsConstructor
class PaymentController {

    private final PaymentCommandUseCase commands;
    private final PaymentQueryUseCase queries;

    /** Rows a single export may contain; larger result sets are truncated (and the audit entry says so). */
    static final int MAX_EXPORT_ROWS = 100_000;

    @GetMapping
    @PreAuthorize("hasAuthority('PAYMENT_READ')")
    ApiResponse<PageResponse<PaymentView>> search(
            @AuthenticationPrincipal AuthenticatedUser user,
            @Valid Filters filters,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "25") @Min(1) @Max(100) int size) {
        return ApiResponse.ok(PageResponse.from(queries.search(user.organizationId(), criteria(user, filters),
                PageQuery.of(page, size), filters.sortOrder()), v -> v));
    }

    /**
     * Every payment that matches the filters (not just one page), as CSV. Amounts are plain
     * decimals and times are ISO-8601 UTC so the file is machine readable in any locale.
     */
    @GetMapping(value = "/export", produces = "text/csv")
    @PreAuthorize("hasAuthority('PAYMENT_READ')")
    void export(@AuthenticationPrincipal AuthenticatedUser user, @Valid Filters filters, HttpServletRequest http,
                HttpServletResponse response) {
        PaymentSearchCriteria criteria = criteria(user, filters);
        try (CsvWriter csv = CsvWriter.attachment(response, "payments-" + LocalDate.now(ZoneOffset.UTC) + ".csv")) {
            csv.row(List.of("reference", "merchant_reference", "created_at", "status", "amount", "currency",
                    "provider", "method", "customer", "country", "risk_score", "risk_level", "latency_ms",
                    "failure_code", "failure_message", "stuck", "retry_count"));
            queries.export(user.actor(), criteria, filters.sortOrder(), MAX_EXPORT_ROWS, p -> csv.row(Arrays.asList(
                    p.reference(), p.merchantReference(), p.createdAt(), p.status(), p.amount().toPlainString(),
                    p.currency(), p.providerCode(), p.method(), p.customerRef(), p.country(), p.riskScore(),
                    p.riskLevel(), p.latencyMs(), p.failureCode(), p.failureMessage(), p.stuck(), p.retryCount())),
                    context(http));
        }
    }

    private PaymentSearchCriteria criteria(AuthenticatedUser user, Filters f) {
        Long providerId = f.provider() == null ? null
                : queries.providerIdFor(user.organizationId(), f.provider()).orElse(-1L);
        return new PaymentSearchCriteria(f.status(), providerId, f.method(), f.risk(), f.currency(), f.minAmount(),
                f.maxAmount(), f.customer(), f.q(), f.country(), f.stuck(), f.from(), f.to());
    }

    /** Query-string filters shared by the list and the export. */
    record Filters(Set<PaymentStatus> status,
                   String provider,
                   PaymentMethod method,
                   RiskAssessment.RiskLevel risk,
                   @Pattern(regexp = "^[A-Za-z]{3}$") String currency,
                   BigDecimal minAmount,
                   BigDecimal maxAmount,
                   @Size(max = 100) String customer,
                   @Size(max = 100) String q,
                   @Pattern(regexp = "^[A-Za-z]{2}$") String country,
                   Boolean stuck,
                   @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
                   @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
                   PaymentSort.Field sort,
                   @Pattern(regexp = "^(asc|desc)$") String dir) {

        PaymentSort sortOrder() {
            return sort == null ? PaymentSort.NEWEST_FIRST : new PaymentSort(sort, "asc".equals(dir));
        }
    }

    @GetMapping("/{reference}")
    @PreAuthorize("hasAuthority('PAYMENT_READ')")
    ApiResponse<PaymentQueryUseCase.PaymentDetails> get(@AuthenticationPrincipal AuthenticatedUser user,
                                                        @PathVariable String reference) {
        return ApiResponse.ok(queries.get(user.organizationId(), reference));
    }

    @PostMapping
    @PreAuthorize("hasAuthority('PAYMENT_WRITE')")
    ResponseEntity<ApiResponse<PaymentView>> ingest(@AuthenticationPrincipal AuthenticatedUser user,
                                                    @RequestHeader(name = "Idempotency-Key", required = false)
                                                    @Size(max = 100) String idempotencyKey,
                                                    @Valid @RequestBody IngestRequest request,
                                                    HttpServletRequest http) {
        var result = commands.ingest(user.actor(), request.toCommand(idempotencyKey), context(http));
        return ResponseEntity.status(result.replayed() ? HttpStatus.OK : HttpStatus.CREATED)
                .header("Idempotent-Replayed", String.valueOf(result.replayed()))
                .body(ApiResponse.ok(result.payment()));
    }

    @PostMapping("/{reference}/status")
    @PreAuthorize("hasAuthority('PAYMENT_WRITE')")
    ApiResponse<PaymentView> changeStatus(@AuthenticationPrincipal AuthenticatedUser user,
                                          @PathVariable String reference,
                                          @Valid @RequestBody StatusChangeRequest request, HttpServletRequest http) {
        return ApiResponse.ok(commands.changeStatus(user.actor(), reference,
                new PaymentCommandUseCase.StatusChangeCommand(request.status(), request.reason(),
                        request.failureCode(), request.failureMessage(), request.latencyMs()), context(http)));
    }

    @PostMapping("/{reference}/retry")
    @PreAuthorize("hasAuthority('PAYMENT_WRITE')")
    ApiResponse<PaymentView> retry(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable String reference,
                                   HttpServletRequest http) {
        return ApiResponse.ok(commands.retry(user.actor(), reference, context(http)));
    }

    private static RequestContext context(HttpServletRequest request) {
        ClientInfo info = ClientInfo.from(request);
        return new RequestContext(info.ipAddress(), info.userAgent());
    }

    record IngestRequest(
            @Size(max = 100) String merchantReference,
            @NotNull @DecimalMin(value = "0.0", inclusive = false) BigDecimal amount,
            @NotBlank @Pattern(regexp = "^[A-Za-z]{3}$") String currency,
            // Omitted or "AUTO": smart routing picks the provider.
            @Size(max = 60) String providerCode,
            @NotBlank @Size(max = 100) String customerRef,
            @NotNull PaymentMethod method,
            @Pattern(regexp = "^\\d{4}$") String cardLast4,
            @Pattern(regexp = "^[A-Za-z]{2}$") String country,
            PaymentStatus outcome,
            @Size(max = 60) String failureCode,
            @Size(max = 500) String failureMessage,
            @Min(0) @Max(600000) Integer latencyMs,
            @Size(max = 140) String counterpartyName,
            @Pattern(regexp = "^\\d{6,8}$") String cardBin,
            @Email @Size(max = 320) String customerEmail) {

        PaymentCommandUseCase.IngestCommand toCommand(String idempotencyKey) {
            // Merchant systems always know the card they charged. Provider webhooks may not include it,
            // so the domain accepts a card payment without last 4 digits and only this API demands them.
            if (method == PaymentMethod.CARD && (cardLast4 == null || cardLast4.isBlank())) {
                throw new com.payops.shared.domain.DomainException("INVALID_CARD", "Card payments require the last 4 digits");
            }
            return new PaymentCommandUseCase.IngestCommand(idempotencyKey, merchantReference, amount, currency,
                    providerCode, customerRef, method, cardLast4, country, outcome, failureCode, failureMessage, latencyMs,
                    counterpartyName == null || counterpartyName.isBlank() ? null : counterpartyName.trim(),
                    cardBin == null || cardBin.isBlank() ? null : cardBin,
                    customerEmail == null || customerEmail.isBlank() ? null : customerEmail.trim());
        }
    }

    record StatusChangeRequest(@NotNull PaymentStatus status,
                               @Size(max = 500) String reason,
                               @Size(max = 60) String failureCode,
                               @Size(max = 500) String failureMessage,
                               @Min(0) @Max(600000) Integer latencyMs) {
    }
}
