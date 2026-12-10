package com.payops.screening.adapter.input.web;

import com.payops.screening.application.port.input.SanctionsListUseCase;
import com.payops.screening.application.port.input.SanctionsListUseCase.Overview;
import com.payops.screening.application.port.input.SanctionsListUseCase.RefreshOutcome;
import com.payops.screening.application.port.input.ScreeningReviewUseCase;
import com.payops.screening.application.port.input.ScreeningReviewUseCase.ReviewResult;
import com.payops.screening.application.port.input.ScreeningUseCase;
import com.payops.screening.application.port.input.ScreeningUseCase.CheckResult;
import com.payops.screening.domain.HitStatus;
import com.payops.screening.domain.ScreeningHit;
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
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Sanctions screening: compliance review of hits, list status and refresh, ad-hoc name checks.
 */
@Tag(name = "Screening")
@Validated
@RestController
@RequestMapping("/api/v1/screening")
@RequiredArgsConstructor
class ScreeningController {

    private final ScreeningReviewUseCase reviews;
    private final ScreeningUseCase screening;
    private final SanctionsListUseCase lists;

    @GetMapping("/hits")
    @PreAuthorize("hasAuthority('SCREENING_REVIEW')")
    ApiResponse<PageResponse<ScreeningHit>> hits(@AuthenticationPrincipal AuthenticatedUser user,
                                                 @RequestParam(required = false) HitStatus status,
                                                 @RequestParam(defaultValue = "0") @Min(0) int page,
                                                 @RequestParam(defaultValue = "25") @Min(1) @Max(100) int size) {
        return ApiResponse.ok(PageResponse.from(reviews.hits(user.organizationId(), status, PageQuery.of(page, size)),
                h -> h));
    }

    @PostMapping("/hits/{id}/review")
    @PreAuthorize("hasAuthority('SCREENING_REVIEW')")
    ApiResponse<ReviewResult> review(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable long id,
                                     @Valid @RequestBody ReviewRequest request, HttpServletRequest http) {
        return ApiResponse.ok(reviews.review(user.actor(), id, request.decision(), request.note(), context(http)));
    }

    @GetMapping("/lists")
    @PreAuthorize("hasAuthority('SCREENING_REVIEW')")
    ApiResponse<Overview> lists() {
        return ApiResponse.ok(lists.overview());
    }

    @PostMapping("/lists/refresh")
    @PreAuthorize("hasAuthority('USER_MANAGE')")
    ApiResponse<List<RefreshOutcome>> refresh(@AuthenticationPrincipal AuthenticatedUser user,
                                              HttpServletRequest http) {
        return ApiResponse.ok(lists.refresh(user.actor(), context(http)));
    }

    @PostMapping("/check")
    @PreAuthorize("hasAuthority('SCREENING_REVIEW')")
    ApiResponse<CheckResult> check(@Valid @RequestBody CheckRequest request) {
        return ApiResponse.ok(screening.check(request.name(), request.country()));
    }

    private static RequestContext context(HttpServletRequest request) {
        ClientInfo info = ClientInfo.from(request);
        return new RequestContext(info.ipAddress(), info.userAgent());
    }

    record ReviewRequest(@NotNull HitStatus decision, @NotBlank @Size(max = 1000) String note) {
    }

    record CheckRequest(@NotBlank @Size(max = 140) String name, @Pattern(regexp = "^[A-Za-z]{2}$") String country) {
    }
}
