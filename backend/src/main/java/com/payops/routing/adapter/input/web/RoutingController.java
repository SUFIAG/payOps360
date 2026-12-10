package com.payops.routing.adapter.input.web;

import com.payops.routing.application.port.input.RoutingInsightUseCase;
import com.payops.routing.application.port.input.RoutingInsightUseCase.ProviderRoutingStatus;
import com.payops.routing.application.port.input.RoutingInsightUseCase.Simulation;
import com.payops.routing.application.port.input.RoutingRuleUseCase;
import com.payops.routing.domain.CandidateEvaluation;
import com.payops.routing.domain.CandidateVerdict;
import com.payops.routing.domain.RoutingAttempt;
import com.payops.routing.domain.RoutingConditions;
import com.payops.routing.domain.RoutingContext;
import com.payops.routing.domain.RoutingDecision;
import com.payops.routing.domain.RoutingRule;
import com.payops.routing.domain.RoutingStrategy;
import com.payops.routing.domain.RoutingTarget;
import com.payops.shared.adapter.web.ApiResponse;
import com.payops.shared.adapter.web.AuthenticatedUser;
import com.payops.shared.adapter.web.ClientInfo;
import com.payops.shared.application.RequestContext;
import com.payops.shared.domain.NotFoundException;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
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
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Smart routing: rule administration and simulation (ROUTING_MANAGE), stored decisions of
 * payments (PAYMENT_READ).
 */
@Tag(name = "Routing")
@Validated
@RestController
@RequestMapping("/api/v1/routing")
@RequiredArgsConstructor
class RoutingController {

    private final RoutingRuleUseCase rules;
    private final RoutingInsightUseCase insights;

    @GetMapping("/rules")
    @PreAuthorize("hasAuthority('ROUTING_MANAGE')")
    ApiResponse<List<RuleView>> list(@AuthenticationPrincipal AuthenticatedUser user) {
        return ApiResponse.ok(rules.list(user.organizationId()).stream().map(RuleView::of).toList());
    }

    @PostMapping("/rules")
    @PreAuthorize("hasAuthority('ROUTING_MANAGE')")
    ResponseEntity<ApiResponse<RuleView>> create(@AuthenticationPrincipal AuthenticatedUser user,
                                                 @Valid @RequestBody RuleRequest request, HttpServletRequest http) {
        RoutingRule rule = rules.create(user.actor(), request.toCommand(), context(http));
        return ResponseEntity.status(201).body(ApiResponse.ok(RuleView.of(rule)));
    }

    @PutMapping("/rules/{id}")
    @PreAuthorize("hasAuthority('ROUTING_MANAGE')")
    ApiResponse<RuleView> update(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable long id,
                                 @Valid @RequestBody RuleRequest request, HttpServletRequest http) {
        return ApiResponse.ok(RuleView.of(rules.update(user.actor(), id, request.toCommand(), context(http))));
    }

    @DeleteMapping("/rules/{id}")
    @PreAuthorize("hasAuthority('ROUTING_MANAGE')")
    ResponseEntity<Void> delete(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable long id,
                                HttpServletRequest http) {
        rules.delete(user.actor(), id, context(http));
        return ResponseEntity.noContent().build();
    }

    @PutMapping("/rules/order")
    @PreAuthorize("hasAuthority('ROUTING_MANAGE')")
    ApiResponse<List<RuleView>> reorder(@AuthenticationPrincipal AuthenticatedUser user,
                                        @Valid @RequestBody OrderRequest request, HttpServletRequest http) {
        return ApiResponse.ok(rules.reorder(user.actor(), request.ids(), context(http)).stream()
                .map(RuleView::of).toList());
    }

    @PostMapping("/simulate")
    @PreAuthorize("hasAuthority('ROUTING_MANAGE')")
    ApiResponse<SimulationView> simulate(@AuthenticationPrincipal AuthenticatedUser user,
                                         @Valid @RequestBody SimulateRequest request) {
        RoutingContext payment = new RoutingContext(request.amount(), request.currency(), request.method(),
                request.country(), request.customerRef(), firstNonBlank(request.paymentKey(), request.customerRef()));
        return ApiResponse.ok(SimulationView.of(insights.simulate(user.organizationId(), payment,
                request.simulateFailureCode())));
    }

    @GetMapping("/providers")
    @PreAuthorize("hasAuthority('ROUTING_MANAGE')")
    ApiResponse<List<ProviderRoutingStatus>> providers(@AuthenticationPrincipal AuthenticatedUser user) {
        return ApiResponse.ok(insights.providerStatus(user.organizationId()));
    }

    @GetMapping("/decisions/{paymentReference}")
    @PreAuthorize("hasAuthority('PAYMENT_READ')")
    ApiResponse<DecisionView> decision(@AuthenticationPrincipal AuthenticatedUser user,
                                       @PathVariable @Size(max = 40) String paymentReference) {
        return ApiResponse.ok(insights.decisionFor(user.organizationId(), paymentReference).map(DecisionView::of)
                .orElseThrow(() -> new NotFoundException("RoutingDecision", paymentReference)));
    }

    private static RequestContext context(HttpServletRequest request) {
        ClientInfo info = ClientInfo.from(request);
        return new RequestContext(info.ipAddress(), info.userAgent());
    }

    private static String firstNonBlank(String a, String b) {
        return a != null && !a.isBlank() ? a : b;
    }

    // ------------------------------------------------------------------- DTOs

    record ConditionsDto(@Size(max = 20) List<@Pattern(regexp = "^[A-Za-z]{3}$") String> currencies,
                         @Size(max = 10) List<@Pattern(regexp = "^[A-Za-z_]{2,30}$") String> methods,
                         @Size(max = 50) List<@Pattern(regexp = "^[A-Za-z]{2}$") String> countries,
                         @DecimalMin("0") BigDecimal minAmount,
                         @DecimalMin("0") BigDecimal maxAmount,
                         @Size(max = 60) String customerPrefix) {

        RoutingConditions toDomain() {
            return new RoutingConditions(set(currencies), set(methods), set(countries), minAmount, maxAmount,
                    customerPrefix);
        }

        static ConditionsDto of(RoutingConditions c) {
            return new ConditionsDto(List.copyOf(c.currencies()), List.copyOf(c.methods()), List.copyOf(c.countries()),
                    c.minAmount(), c.maxAmount(), c.customerPrefix());
        }

        private static Set<String> set(List<String> values) {
            return values == null ? Set.of() : new LinkedHashSet<>(values);
        }
    }

    record TargetDto(@NotBlank @Size(max = 60) String providerCode, @Min(0) @Max(100) int weight) {
    }

    record RuleRequest(@NotBlank @Size(max = 120) String name,
                       Boolean enabled,
                       Boolean defaultRule,
                       @Valid ConditionsDto conditions,
                       @NotNull RoutingStrategy strategy,
                       @NotEmpty @Size(max = RoutingRule.MAX_TARGETS) List<@Valid TargetDto> targets,
                       Long version) {

        RoutingRuleUseCase.RuleCommand toCommand() {
            return new RoutingRuleUseCase.RuleCommand(name, enabled == null || enabled, Boolean.TRUE.equals(defaultRule),
                    conditions == null ? RoutingConditions.none() : conditions.toDomain(), strategy,
                    targets.stream().map(t -> new RoutingTarget(t.providerCode(), t.weight())).toList(), version);
        }
    }

    record OrderRequest(@NotNull @Size(max = 100) List<@NotNull Long> ids) {
    }

    record SimulateRequest(@NotNull @DecimalMin(value = "0.0", inclusive = false) BigDecimal amount,
                           @NotBlank @Pattern(regexp = "^[A-Za-z]{3}$") String currency,
                           @NotBlank @Pattern(regexp = "^[A-Za-z_]{2,30}$") String method,
                           @Pattern(regexp = "^[A-Za-z]{2}$") String country,
                           @Size(max = 100) String customerRef,
                           @Size(max = 100) String paymentKey,
                           @Size(max = 60) String simulateFailureCode) {
    }

    record RuleView(long id, String name, int priority, boolean enabled, boolean defaultRule,
                    ConditionsDto conditions, RoutingStrategy strategy, List<TargetDto> targets, String updatedBy,
                    Instant updatedAt, long version) {

        static RuleView of(RoutingRule r) {
            return new RuleView(r.id(), r.name(), r.priority(), r.enabled(), r.defaultRule(),
                    ConditionsDto.of(r.conditions()), r.strategy(),
                    r.targets().stream().map(t -> new TargetDto(t.providerCode(), t.weight())).toList(),
                    r.updatedBy(), r.updatedAt(), r.version());
        }
    }

    record CandidateView(String providerCode, int rank, CandidateVerdict verdict, boolean eligible, BigDecimal score,
                         String detail) {

        static CandidateView of(CandidateEvaluation c) {
            return new CandidateView(c.providerCode(), c.rank(), c.verdict(), c.eligible(), c.score(), c.detail());
        }
    }

    record SimulationView(String chosenProvider, Long ruleId, String ruleName, RoutingStrategy strategy,
                          List<CandidateView> candidates, List<String> eligibleOrder, List<String> reasons,
                          List<RoutingAttempt> attempts) {

        static SimulationView of(Simulation s) {
            return new SimulationView(s.chosenProvider(), s.plan().ruleId(), s.plan().ruleName(), s.plan().strategy(),
                    s.plan().candidates().stream().map(CandidateView::of).toList(), s.plan().eligibleOrder(),
                    s.plan().reasons(), s.attempts());
        }
    }

    record DecisionView(String paymentReference, Long ruleId, String ruleName, RoutingStrategy strategy,
                        String chosenProvider, boolean failedOver, List<CandidateView> candidates,
                        List<String> reasons, List<RoutingAttempt> attempts, Instant createdAt) {

        static DecisionView of(RoutingDecision d) {
            return new DecisionView(d.paymentReference(), d.ruleId(), d.ruleName(), d.strategy(), d.chosenProvider(),
                    d.failedOver(), d.candidates().stream().map(CandidateView::of).toList(), d.reasons(),
                    d.attempts(), d.createdAt());
        }
    }
}
