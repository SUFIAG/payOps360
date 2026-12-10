package com.payops.analytics.adapter.input.web;

import com.payops.analytics.application.port.input.AnalyticsUseCase;
import com.payops.analytics.application.port.input.FxRateUseCase;
import com.payops.analytics.domain.AnalyticsModels.Breakdown;
import com.payops.analytics.domain.AnalyticsModels.Corridor;
import com.payops.analytics.domain.AnalyticsModels.Overview;
import com.payops.analytics.domain.AnalyticsModels.ProviderPerformance;
import com.payops.analytics.domain.AnalyticsModels.TimeBucket;
import com.payops.analytics.domain.FxRates;
import com.payops.shared.adapter.web.ApiResponse;
import com.payops.shared.adapter.web.AuthenticatedUser;
import com.payops.shared.adapter.web.ClientInfo;
import com.payops.shared.application.RequestContext;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Windows are expressed as ISO-8601 durations, e.g. {@code PT24H}, {@code P7D}.
 */
@Tag(name = "Analytics")
@RestController
@RequestMapping("/api/v1/analytics")
@PreAuthorize("hasAuthority('ANALYTICS_READ') or hasAuthority('PAYMENT_READ')")
@RequiredArgsConstructor
class AnalyticsController {

    private final AnalyticsUseCase analytics;
    private final FxRateUseCase fxRates;

    /**
     * Indicative rates the console uses to show USD aggregates in the organisation's base
     * currency. Never used for settlement. {@code asOf} is null while the built-in table is in
     * force (source {@code BUILT_IN}); otherwise it is the reference time of the feed.
     */
    @GetMapping("/fx")
    ApiResponse<FxTable> fx() {
        return ApiResponse.ok(FxTable.of(fxRates.current()));
    }

    /** Fetches today's reference rates now instead of waiting for the daily job. */
    @PostMapping("/fx/refresh")
    @PreAuthorize("hasAuthority('USER_MANAGE')")
    ApiResponse<FxTable> refreshFx(@AuthenticationPrincipal AuthenticatedUser user, HttpServletRequest http) {
        ClientInfo info = ClientInfo.from(http);
        return ApiResponse.ok(FxTable.of(fxRates.refresh(user.actor(),
                new RequestContext(info.ipAddress(), info.userAgent()))));
    }

    record FxTable(String base, Map<String, BigDecimal> rates, boolean indicative, Instant asOf, String source) {
        static FxTable of(FxRates.Snapshot snapshot) {
            return new FxTable("USD", new TreeMap<>(snapshot.perUsd()), true, snapshot.asOf(), snapshot.source());
        }
    }

    @GetMapping("/overview")
    ApiResponse<Overview> overview(@AuthenticationPrincipal AuthenticatedUser user,
                                   @RequestParam(defaultValue = "PT24H") Duration window) {
        return ApiResponse.ok(analytics.overview(user.organizationId(), window));
    }

    @GetMapping("/timeseries")
    ApiResponse<List<TimeBucket>> timeseries(@AuthenticationPrincipal AuthenticatedUser user,
                                             @RequestParam(defaultValue = "PT24H") Duration window,
                                             @RequestParam(defaultValue = "PT1H") Duration bucket) {
        return ApiResponse.ok(analytics.timeseries(user.organizationId(), window, bucket));
    }

    @GetMapping("/providers")
    ApiResponse<List<ProviderPerformance>> providers(@AuthenticationPrincipal AuthenticatedUser user,
                                                     @RequestParam(defaultValue = "PT24H") Duration window) {
        return ApiResponse.ok(analytics.providerPerformance(user.organizationId(), window));
    }

    @GetMapping("/failure-reasons")
    ApiResponse<List<Breakdown>> failureReasons(@AuthenticationPrincipal AuthenticatedUser user,
                                                @RequestParam(defaultValue = "PT24H") Duration window) {
        return ApiResponse.ok(analytics.failureReasons(user.organizationId(), window));
    }

    @GetMapping("/methods")
    ApiResponse<List<Breakdown>> methods(@AuthenticationPrincipal AuthenticatedUser user,
                                         @RequestParam(defaultValue = "PT24H") Duration window) {
        return ApiResponse.ok(analytics.methodMix(user.organizationId(), window));
    }

    @GetMapping("/risk")
    ApiResponse<List<Breakdown>> risk(@AuthenticationPrincipal AuthenticatedUser user,
                                      @RequestParam(defaultValue = "PT24H") Duration window) {
        return ApiResponse.ok(analytics.riskDistribution(user.organizationId(), window));
    }

    @GetMapping("/corridors")
    ApiResponse<List<Corridor>> corridors(@AuthenticationPrincipal AuthenticatedUser user,
                                          @RequestParam(defaultValue = "PT24H") Duration window) {
        return ApiResponse.ok(analytics.corridors(user.organizationId(), window));
    }
}
