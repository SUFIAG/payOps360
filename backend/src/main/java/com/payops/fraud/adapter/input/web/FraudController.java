package com.payops.fraud.adapter.input.web;

import com.payops.fraud.application.port.input.FraudReviewUseCase;
import com.payops.fraud.application.port.input.FraudReviewUseCase.CaseFilter;
import com.payops.fraud.application.port.input.FraudReviewUseCase.ReviewResult;
import com.payops.fraud.application.port.input.FraudRulesUseCase;
import com.payops.fraud.application.port.input.FraudRulesUseCase.BacktestResult;
import com.payops.fraud.domain.CaseStatus;
import com.payops.fraud.domain.FraudCase;
import com.payops.fraud.domain.FraudDecision;
import com.payops.fraud.domain.FraudListEntry;
import com.payops.fraud.domain.FraudRule;
import com.payops.fraud.domain.FraudRuleSet;
import com.payops.fraud.domain.FraudRuleType;
import com.payops.fraud.domain.FraudThresholds;
import com.payops.fraud.domain.ListKind;
import com.payops.fraud.domain.ListType;
import com.payops.fraud.domain.RuleMode;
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

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Fraud rules engine: versioned rule sets, block/allow lists and backtests (FRAUD_MANAGE),
 * and the review queue (FRAUD_REVIEW).
 */
@Tag(name = "Fraud")
@Validated
@RestController
@RequestMapping("/api/v1/fraud")
@RequiredArgsConstructor
class FraudController {

    private final FraudRulesUseCase rules;
    private final FraudReviewUseCase reviews;

    // ------------------------------------------------------------------ rules

    @GetMapping("/rules")
    @PreAuthorize("hasAuthority('FRAUD_MANAGE')")
    ApiResponse<FraudRuleSet> current(@AuthenticationPrincipal AuthenticatedUser user) {
        return ApiResponse.ok(rules.current(user.organizationId()));
    }

    @GetMapping("/rules/history")
    @PreAuthorize("hasAuthority('FRAUD_MANAGE')")
    ApiResponse<List<FraudRuleSet>> history(@AuthenticationPrincipal AuthenticatedUser user,
                                            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int limit) {
        return ApiResponse.ok(rules.history(user.organizationId(), limit));
    }

    @PutMapping("/rules")
    @PreAuthorize("hasAuthority('FRAUD_MANAGE')")
    ApiResponse<FraudRuleSet> publish(@AuthenticationPrincipal AuthenticatedUser user,
                                      @Valid @RequestBody RuleSetRequest request, HttpServletRequest http) {
        return ApiResponse.ok(rules.publish(user.actor(), request.toDraft(), context(http)));
    }

    @PostMapping("/backtest")
    @PreAuthorize("hasAuthority('FRAUD_MANAGE')")
    ApiResponse<BacktestResult> backtest(@AuthenticationPrincipal AuthenticatedUser user,
                                         @Valid @RequestBody BacktestRequest request) {
        return ApiResponse.ok(rules.backtest(user.actor(), request.ruleSet().toDraft(), request.days()));
    }

    // ------------------------------------------------------------------ lists

    @GetMapping("/lists")
    @PreAuthorize("hasAuthority('FRAUD_MANAGE')")
    ApiResponse<List<FraudListEntry>> lists(@AuthenticationPrincipal AuthenticatedUser user) {
        return ApiResponse.ok(rules.listEntries(user.organizationId()));
    }

    @PostMapping("/lists")
    @PreAuthorize("hasAuthority('FRAUD_MANAGE')")
    @ResponseStatus(HttpStatus.CREATED)
    ApiResponse<FraudListEntry> addListEntry(@AuthenticationPrincipal AuthenticatedUser user,
                                             @Valid @RequestBody ListEntryRequest request, HttpServletRequest http) {
        return ApiResponse.ok(rules.addListEntry(user.actor(), new FraudRulesUseCase.NewListEntry(request.listType(),
                request.kind(), request.value(), request.note(), request.expiresAt()), context(http)));
    }

    @DeleteMapping("/lists/{id}")
    @PreAuthorize("hasAuthority('FRAUD_MANAGE')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void removeListEntry(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable long id,
                         HttpServletRequest http) {
        rules.removeListEntry(user.actor(), id, context(http));
    }

    // ------------------------------------------------------------------ review queue

    @GetMapping("/cases")
    @PreAuthorize("hasAuthority('FRAUD_REVIEW')")
    ApiResponse<PageResponse<FraudCase>> cases(@AuthenticationPrincipal AuthenticatedUser user,
                                               @RequestParam(required = false) CaseStatus status,
                                               @RequestParam(required = false) FraudDecision decision,
                                               @RequestParam(required = false) @Size(max = 40) String paymentReference,
                                               @RequestParam(required = false) @Size(max = 100) String customerRef,
                                               @RequestParam(defaultValue = "0") @Min(0) int page,
                                               @RequestParam(defaultValue = "25") @Min(1) @Max(100) int size) {
        return ApiResponse.ok(PageResponse.from(reviews.cases(user.organizationId(),
                new CaseFilter(status, decision, paymentReference, customerRef), PageQuery.of(page, size)), c -> c));
    }

    @PostMapping("/cases/{id}/review")
    @PreAuthorize("hasAuthority('FRAUD_REVIEW')")
    ApiResponse<ReviewResult> review(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable long id,
                                     @Valid @RequestBody ReviewRequest request, HttpServletRequest http) {
        return ApiResponse.ok(reviews.review(user.actor(), id, request.decision() == ReviewDecision.APPROVE,
                request.note(), context(http)));
    }

    private static RequestContext context(HttpServletRequest request) {
        ClientInfo info = ClientInfo.from(request);
        return new RequestContext(info.ipAddress(), info.userAgent());
    }

    // ------------------------------------------------------------------ requests

    enum ReviewDecision { APPROVE, DECLINE }

    record ReviewRequest(@NotNull ReviewDecision decision, @NotBlank @Size(max = 1000) String note) {
    }

    record RuleRequest(@Size(max = 40) String id, @NotBlank @Size(max = 100) String name, @NotNull FraudRuleType type,
                       @Min(0) @Max(FraudRule.MAX_WEIGHT) int weight, Boolean enabled, RuleMode mode,
                       BigDecimal threshold, Integer windowMinutes, @Size(max = 3) String currency,
                       @Size(max = FraudRule.MAX_VALUES) List<@Size(max = 140) String> values, Integer startHour,
                       Integer endHour) {

        FraudRule toRule() {
            String key = id == null || id.isBlank() ? "r-" + UUID.randomUUID().toString().substring(0, 8) : id.trim();
            return new FraudRule(key, name, type, weight, enabled == null || enabled, mode, threshold, windowMinutes,
                    currency, values, startHour, endHour);
        }
    }

    record RuleSetRequest(@NotNull @Size(max = 100) List<@Valid @NotNull RuleRequest> rules,
                          @Min(1) @Max(FraudThresholds.MAX) int reviewAt,
                          @Min(1) @Max(FraudThresholds.MAX) int blockAt,
                          @Size(max = 500) String note) {

        FraudRulesUseCase.Draft toDraft() {
            return new FraudRulesUseCase.Draft(rules.stream().map(RuleRequest::toRule).toList(),
                    new FraudThresholds(reviewAt, blockAt), note);
        }
    }

    record BacktestRequest(@NotNull @Valid RuleSetRequest ruleSet,
                           @Min(1) @Max(FraudRulesUseCase.MAX_BACKTEST_DAYS) int days) {
    }

    record ListEntryRequest(@NotNull ListType listType, @NotNull ListKind kind, @NotBlank @Size(max = 140) String value,
                            @Size(max = 500) String note, Instant expiresAt) {
    }
}
