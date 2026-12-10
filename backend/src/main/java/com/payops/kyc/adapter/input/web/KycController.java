package com.payops.kyc.adapter.input.web;

import com.payops.kyc.application.port.input.KycUseCase;
import com.payops.kyc.application.port.input.KycUseCase.Filter;
import com.payops.kyc.application.port.input.KycUseCase.ProfileCommand;
import com.payops.kyc.application.port.input.KycUseCase.WebhookSettings;
import com.payops.kyc.domain.KycEvent;
import com.payops.kyc.domain.KycProfile;
import com.payops.kyc.domain.KycStatus;
import com.payops.kyc.domain.PartyType;
import com.payops.kyc.domain.RiskLevel;
import com.payops.shared.adapter.web.ApiResponse;
import com.payops.shared.adapter.web.AuthenticatedUser;
import com.payops.shared.adapter.web.ClientInfo;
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

import java.time.LocalDate;
import java.util.List;

/** Customer due diligence (KYC) with sanctions and PEP screening. */
@Tag(name = "KYC")
@Validated
@RestController
@RequestMapping("/api/v1/kyc")
@RequiredArgsConstructor
class KycController {

    private static final String READ = "hasAnyAuthority('KYC_MANAGE', 'KYC_REVIEW')";

    private final KycUseCase kyc;

    @GetMapping("/profiles")
    @PreAuthorize(READ)
    ApiResponse<PageResponse<KycProfile>> search(@AuthenticationPrincipal AuthenticatedUser user,
                                                 @RequestParam(required = false) KycStatus status,
                                                 @RequestParam(required = false) RiskLevel risk,
                                                 @RequestParam(required = false) @Size(max = 100) String q,
                                                 @RequestParam(defaultValue = "0") @Min(0) int page,
                                                 @RequestParam(defaultValue = "25") @Min(1) @Max(100) int size) {
        return ApiResponse.ok(PageResponse.from(kyc.search(user.organizationId(), new Filter(status, risk, q),
                PageQuery.of(page, size)), p -> p));
    }

    /** Creates the profile, or updates it when the customer reference exists. */
    @PutMapping("/profiles")
    @PreAuthorize("hasAuthority('KYC_MANAGE')")
    ApiResponse<KycProfile> upsert(@AuthenticationPrincipal AuthenticatedUser user,
                                   @Valid @RequestBody ProfileRequest r, HttpServletRequest http) {
        return ApiResponse.ok(kyc.upsert(user.actor(), new ProfileCommand(r.customerRef(), r.partyType(), r.fullName(),
                r.country(), r.dateOfBirth(), r.registrationNo()), context(http)));
    }

    @GetMapping("/profiles/{id}")
    @PreAuthorize(READ)
    ApiResponse<KycProfile> get(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable long id) {
        return ApiResponse.ok(kyc.get(user.organizationId(), id));
    }

    /** Lookup for merchant systems: the KYC status of one customer. */
    @GetMapping("/customers/{customerRef}")
    @PreAuthorize(READ)
    ApiResponse<KycProfile> byCustomer(@AuthenticationPrincipal AuthenticatedUser user,
                                       @PathVariable @Size(max = 100) String customerRef) {
        return ApiResponse.ok(kyc.byCustomer(user.organizationId(), customerRef));
    }

    @GetMapping("/profiles/{id}/events")
    @PreAuthorize(READ)
    ApiResponse<List<KycEvent>> events(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable long id) {
        return ApiResponse.ok(kyc.events(user.organizationId(), id));
    }

    @PostMapping("/profiles/{id}/decision")
    @PreAuthorize("hasAuthority('KYC_REVIEW')")
    ApiResponse<KycProfile> decide(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable long id,
                                   @Valid @RequestBody DecisionRequest r, HttpServletRequest http) {
        return ApiResponse.ok(kyc.decide(user.actor(), id, r.decision() == Decision.VERIFY, r.note(), context(http)));
    }

    @PostMapping("/profiles/{id}/rescreen")
    @PreAuthorize("hasAuthority('KYC_MANAGE')")
    ApiResponse<KycProfile> rescreen(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable long id,
                                     HttpServletRequest http) {
        return ApiResponse.ok(kyc.rescreen(user.actor(), id, context(http)));
    }

    @GetMapping("/webhook")
    @PreAuthorize("hasAuthority('KYC_MANAGE')")
    ApiResponse<WebhookSettings> webhook(@AuthenticationPrincipal AuthenticatedUser user) {
        return ApiResponse.ok(kyc.webhook(user.organizationId()));
    }

    @PostMapping("/webhook/rotate")
    @PreAuthorize("hasAuthority('KYC_MANAGE')")
    ApiResponse<WebhookSettings> rotate(@AuthenticationPrincipal AuthenticatedUser user, HttpServletRequest http) {
        return ApiResponse.ok(kyc.rotateWebhook(user.actor(), context(http)));
    }

    private static RequestContext context(HttpServletRequest request) {
        ClientInfo info = ClientInfo.from(request);
        return new RequestContext(info.ipAddress(), info.userAgent());
    }

    enum Decision { VERIFY, REJECT }

    record ProfileRequest(@NotBlank @Size(max = 100) String customerRef, @NotNull PartyType partyType,
                          @NotBlank @Size(max = 200) String fullName, @Size(max = 2) String country,
                          LocalDate dateOfBirth, @Size(max = 60) String registrationNo) {
    }

    record DecisionRequest(@NotNull Decision decision, @Size(max = 1000) String note) {
    }
}
