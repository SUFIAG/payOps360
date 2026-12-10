package com.payops.billing.adapter.input.web;

import com.payops.billing.application.port.input.InvoiceUseCase;
import com.payops.billing.application.port.input.InvoiceUseCase.RevenueMonth;
import com.payops.billing.domain.BillingProfile;
import com.payops.billing.domain.Invoice;
import com.payops.shared.adapter.persistence.TenantScope;
import com.payops.shared.adapter.web.ApiResponse;
import com.payops.shared.adapter.web.AuthenticatedUser;
import com.payops.shared.adapter.web.ClientInfo;
import com.payops.shared.application.RequestContext;
import com.payops.shared.domain.ConflictException;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.function.Supplier;

/**
 * Tax invoices for the subscription fee. Tenants read their own; the platform operator
 * organisation reads every tenant's, records payments, voids invoices and sees revenue.
 */
@Tag(name = "Invoices")
@Validated
@RestController
@RequestMapping("/api/v1/billing")
@RequiredArgsConstructor
class InvoiceController {

    private final InvoiceUseCase invoices;
    private final com.payops.billing.application.port.input.ZatcaUseCase zatca;

    @GetMapping("/invoices")
    @PreAuthorize("hasAuthority('BILLING_MANAGE')")
    ApiResponse<List<Invoice>> list(@AuthenticationPrincipal AuthenticatedUser user) {
        return ApiResponse.ok(invoices.invoices(user.organizationId()));
    }

    @GetMapping("/invoices/{id}")
    @PreAuthorize("hasAuthority('BILLING_MANAGE')")
    ApiResponse<Invoice> get(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable long id) {
        return ApiResponse.ok(invoices.invoice(user.organizationId(), id));
    }

    @GetMapping("/profile")
    @PreAuthorize("hasAuthority('BILLING_MANAGE')")
    ApiResponse<BillingProfile> profile(@AuthenticationPrincipal AuthenticatedUser user) {
        return ApiResponse.ok(invoices.profile(user.organizationId()).orElse(null));
    }

    @PutMapping("/profile")
    @PreAuthorize("hasAuthority('BILLING_MANAGE')")
    ApiResponse<BillingProfile> saveProfile(@AuthenticationPrincipal AuthenticatedUser user,
                                            @Valid @RequestBody ProfileRequest r, HttpServletRequest http) {
        return ApiResponse.ok(invoices.saveProfile(user.actor(), new BillingProfile(r.legalName(), r.vatNumber(),
                r.crNumber(), r.addressLine(), r.city(), r.postalCode(), r.country(), r.billingEmail()), context(http)));
    }

    // ------------------------------------------------------------------ platform operator

    @GetMapping("/operator/invoices")
    @PreAuthorize("hasAuthority('BILLING_MANAGE')")
    ApiResponse<List<Invoice>> all(@AuthenticationPrincipal AuthenticatedUser user,
                                   @RequestParam(required = false) Invoice.Status status,
                                   @RequestParam(defaultValue = "200") @Min(1) @Max(500) int limit) {
        return ApiResponse.ok(asOperator(user, () -> invoices.allInvoices(status, limit)));
    }

    @PostMapping("/operator/invoices/{id}/paid")
    @PreAuthorize("hasAuthority('BILLING_MANAGE')")
    ApiResponse<Invoice> paid(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable long id,
                              @Valid @RequestBody PaidRequest r, HttpServletRequest http) {
        return ApiResponse.ok(asOperator(user, () -> invoices.markPaid(user.actor(), id, r.paymentReference(),
                context(http))));
    }

    @PostMapping("/operator/invoices/{id}/void")
    @PreAuthorize("hasAuthority('BILLING_MANAGE')")
    ApiResponse<Invoice> voidInvoice(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable long id,
                                     @Valid @RequestBody VoidRequest r, HttpServletRequest http) {
        return ApiResponse.ok(asOperator(user, () -> invoices.voidInvoice(user.actor(), id, r.reason(),
                context(http))));
    }

    @GetMapping("/operator/revenue")
    @PreAuthorize("hasAuthority('BILLING_MANAGE')")
    ApiResponse<List<RevenueMonth>> revenue(@AuthenticationPrincipal AuthenticatedUser user,
                                            @RequestParam @Min(2020) @Max(2100) int year) {
        return ApiResponse.ok(asOperator(user, () -> invoices.revenue(year)));
    }

    @GetMapping("/invoices/{id}/zatca")
    @PreAuthorize("hasAuthority('BILLING_MANAGE')")
    ApiResponse<com.payops.billing.application.port.input.ZatcaUseCase.DocumentView> zatcaDocument(
            @AuthenticationPrincipal AuthenticatedUser user, @PathVariable long id) {
        return ApiResponse.ok(zatca.document(user.organizationId(), id).orElse(null));
    }

    @GetMapping(value = "/invoices/{id}/zatca/xml", produces = "application/xml")
    @PreAuthorize("hasAuthority('BILLING_MANAGE')")
    org.springframework.http.ResponseEntity<String> zatcaXml(@AuthenticationPrincipal AuthenticatedUser user,
                                                             @PathVariable long id) {
        return zatca.xml(user.organizationId(), id)
                .map(x -> org.springframework.http.ResponseEntity.ok()
                        .header("Content-Disposition", "attachment; filename=\"invoice-" + id + ".xml\"").body(x))
                .orElseGet(() -> org.springframework.http.ResponseEntity.notFound().build());
    }

    @GetMapping("/operator/zatca")
    @PreAuthorize("hasAuthority('BILLING_MANAGE')")
    ApiResponse<com.payops.billing.application.port.input.ZatcaUseCase.Status> zatcaStatus(
            @AuthenticationPrincipal AuthenticatedUser user) {
        return ApiResponse.ok(asOperator(user, () -> zatca.status(user.actor())));
    }

    @PostMapping("/operator/zatca/onboard")
    @PreAuthorize("hasAuthority('BILLING_MANAGE')")
    ApiResponse<com.payops.billing.application.port.input.ZatcaUseCase.Status> zatcaOnboard(
            @AuthenticationPrincipal AuthenticatedUser user, @Valid @RequestBody OnboardRequest r, HttpServletRequest http) {
        return ApiResponse.ok(asOperator(user, () -> zatca.onboard(user.actor(), r.environment(), r.otp(), context(http))));
    }

    @PostMapping("/operator/zatca/invoices/{id}/resubmit")
    @PreAuthorize("hasAuthority('BILLING_MANAGE')")
    ApiResponse<com.payops.billing.application.port.input.ZatcaUseCase.DocumentView> zatcaResubmit(
            @AuthenticationPrincipal AuthenticatedUser user, @PathVariable long id, HttpServletRequest http) {
        return ApiResponse.ok(asOperator(user, () -> zatca.resubmit(user.actor(), id, context(http))));
    }

    /**
     * Operator calls read across tenants, so they run in system data scope, and only after the
     * caller's organisation is confirmed to be the platform operator.
     */
    private <T> T asOperator(AuthenticatedUser user, Supplier<T> call) {
        if (!invoices.isPlatformOperator(user.organizationId())) {
            throw new ConflictException("NOT_PLATFORM_OPERATOR",
                    "Only the platform operator organisation can manage invoices");
        }
        TenantScope.system();
        try {
            return call.get();
        } finally {
            TenantScope.tenant(user.organizationId());
        }
    }

    private static RequestContext context(HttpServletRequest request) {
        ClientInfo info = ClientInfo.from(request);
        return new RequestContext(info.ipAddress(), info.userAgent());
    }

    record ProfileRequest(@NotBlank @Size(max = 200) String legalName, @Size(max = 15) String vatNumber,
                          @Size(max = 20) String crNumber, @Size(max = 200) String addressLine,
                          @Size(max = 80) String city, @Size(max = 10) String postalCode,
                          @Size(max = 2) String country, @Size(max = 320) String billingEmail) {
    }

    record OnboardRequest(@jakarta.validation.constraints.NotNull com.payops.billing.domain.ZatcaEnvironment environment,
                          @NotBlank @Size(max = 10) String otp) {
    }

    record PaidRequest(@NotBlank @Size(max = 120) String paymentReference) {
    }

    record VoidRequest(@NotBlank @Size(max = 500) String reason) {
    }
}
