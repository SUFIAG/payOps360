package com.payops.payout.adapter.input.web;

import com.payops.payout.application.port.input.BeneficiaryUseCase;
import com.payops.payout.application.port.input.BeneficiaryUseCase.BeneficiaryCommand;
import com.payops.payout.application.port.input.BeneficiaryUseCase.IbanCheck;
import com.payops.payout.domain.Beneficiary;
import com.payops.payout.domain.BeneficiaryScreeningStatus;
import com.payops.payout.domain.PayoutValidationException;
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
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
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
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;

/** Payout beneficiaries. Screening reviews need SCREENING_REVIEW. */
@Tag(name = "Payouts")
@Validated
@RestController
@RequestMapping("/api/v1/payouts")
@RequiredArgsConstructor
class BeneficiaryController {

    private static final String READ = "hasAnyAuthority('PAYOUT_REQUEST','PAYOUT_APPROVE','SCREENING_REVIEW')";

    private final BeneficiaryUseCase beneficiaries;

    @GetMapping("/beneficiaries")
    @PreAuthorize(READ)
    ApiResponse<PageResponse<BeneficiaryResponse>> search(@AuthenticationPrincipal AuthenticatedUser user,
                                                          @RequestParam(required = false) @Size(max = 100) String q,
                                                          @RequestParam(required = false) BeneficiaryScreeningStatus screeningStatus,
                                                          @RequestParam(defaultValue = "false") boolean includeArchived,
                                                          @RequestParam(defaultValue = "0") @Min(0) int page,
                                                          @RequestParam(defaultValue = "25") @Min(1) @Max(100) int size) {
        return ApiResponse.ok(PageResponse.from(beneficiaries.search(user.organizationId(), q, screeningStatus,
                includeArchived, PageQuery.of(page, size)), BeneficiaryResponse::of));
    }

    @GetMapping("/beneficiaries/{id}")
    @PreAuthorize(READ)
    ApiResponse<BeneficiaryResponse> get(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable long id) {
        return ApiResponse.ok(BeneficiaryResponse.of(beneficiaries.get(user.organizationId(), id)));
    }

    @PostMapping("/beneficiaries")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('PAYOUT_REQUEST')")
    ApiResponse<BeneficiaryResponse> create(@AuthenticationPrincipal AuthenticatedUser user,
                                            @Valid @RequestBody BeneficiaryRequest request, HttpServletRequest http) {
        return ApiResponse.ok(BeneficiaryResponse.of(beneficiaries.create(user.actor(), request.command(),
                context(http))));
    }

    @PutMapping("/beneficiaries/{id}")
    @PreAuthorize("hasAuthority('PAYOUT_REQUEST')")
    ApiResponse<BeneficiaryResponse> update(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable long id,
                                            @Valid @RequestBody BeneficiaryRequest request, HttpServletRequest http) {
        return ApiResponse.ok(BeneficiaryResponse.of(beneficiaries.update(user.actor(), id, request.command(),
                context(http))));
    }

    @PostMapping("/beneficiaries/{id}/archive")
    @PreAuthorize("hasAuthority('PAYOUT_REQUEST')")
    ApiResponse<BeneficiaryResponse> archive(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable long id,
                                             HttpServletRequest http) {
        return ApiResponse.ok(BeneficiaryResponse.of(beneficiaries.archive(user.actor(), id, context(http))));
    }

    @PostMapping("/beneficiaries/{id}/rescreen")
    @PreAuthorize("hasAnyAuthority('PAYOUT_REQUEST','SCREENING_REVIEW')")
    ApiResponse<BeneficiaryResponse> rescreen(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable long id,
                                              HttpServletRequest http) {
        return ApiResponse.ok(BeneficiaryResponse.of(beneficiaries.rescreen(user.actor(), id, context(http))));
    }

    /** {@code decision}: CLEAR (false positive) or BLOCK (confirmed match). */
    @PostMapping("/beneficiaries/{id}/screening-review")
    @PreAuthorize("hasAuthority('SCREENING_REVIEW')")
    ApiResponse<BeneficiaryResponse> review(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable long id,
                                            @Valid @RequestBody ReviewRequest request, HttpServletRequest http) {
        return ApiResponse.ok(BeneficiaryResponse.of(beneficiaries.review(user.actor(), id,
                request.decision() == Decision.BLOCK, request.note(), context(http))));
    }

    @PostMapping("/iban/validate")
    @PreAuthorize(READ)
    ApiResponse<IbanCheck> validateIban(@Valid @RequestBody IbanRequest request) {
        return ApiResponse.ok(beneficiaries.checkIban(request.iban()));
    }

    @ExceptionHandler(PayoutValidationException.class)
    ResponseEntity<ApiResponse<Void>> invalid(PayoutValidationException ex) {
        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY).body(ApiResponse.fail(new ApiError(ex.code(),
                ex.getMessage(), PayoutController.rowFields(ex.errors()), MDC.get(CorrelationIdFilter.MDC_KEY))));
    }

    private static RequestContext context(HttpServletRequest request) {
        ClientInfo info = ClientInfo.from(request);
        return new RequestContext(info.ipAddress(), info.userAgent());
    }

    enum Decision { CLEAR, BLOCK }

    record BeneficiaryRequest(@NotBlank @Size(max = 200) String name, @NotBlank @Size(max = 50) String iban,
                              @Size(max = 2) String country, @Size(max = 3) String currency,
                              @Size(max = 320) String email, @Size(max = 100) String reference) {

        BeneficiaryCommand command() {
            return new BeneficiaryCommand(name, iban, country, currency, email, reference);
        }
    }

    record ReviewRequest(@NotNull Decision decision, @NotBlank @Size(max = 1000) String note) {
    }

    record IbanRequest(@NotBlank @Size(max = 60) String iban) {
    }

    record BeneficiaryResponse(long id, String name, String iban, String country, String currency, String bankCode,
                               String bankName, String email, String reference,
                               BeneficiaryScreeningStatus screeningStatus, String screeningDetail, Instant screenedAt,
                               String reviewedByEmail, Instant reviewedAt, String reviewNote, boolean active,
                               boolean blocksPayout, Instant createdAt, Instant updatedAt, long version) {

        static BeneficiaryResponse of(Beneficiary b) {
            return new BeneficiaryResponse(b.id(), b.name(), b.iban(), b.country(), b.currency(), b.bankCode(),
                    b.bankName(), b.email(), b.reference(), b.screeningStatus(), b.screeningDetail(), b.screenedAt(),
                    b.reviewedByEmail(), b.reviewedAt(), b.reviewNote(), b.active(), b.blocksPayout(), b.createdAt(),
                    b.updatedAt(), b.version());
        }
    }
}
