package com.payops.billing.adapter.input.web;

import com.payops.billing.application.port.input.BillingUseCase;
import com.payops.billing.application.port.input.BillingUseCase.Overview;
import com.payops.billing.domain.Plan;
import com.payops.billing.domain.Statement;
import com.payops.shared.adapter.web.ApiResponse;
import com.payops.shared.adapter.web.AuthenticatedUser;
import com.payops.shared.adapter.web.ClientInfo;
import com.payops.shared.adapter.web.CsvWriter;
import com.payops.shared.application.RequestContext;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.List;

/**
 * Plans, subscription, usage and monthly statements. Amounts in responses are minor units
 * (halalas); the CSV export also carries decimal amounts for accounting tools.
 */
@Tag(name = "Billing")
@RestController
@RequestMapping("/api/v1/billing")
@RequiredArgsConstructor
class BillingController {

    private final BillingUseCase billing;

    @GetMapping("/plans")
    ApiResponse<List<Plan>> plans() {
        return ApiResponse.ok(billing.plans());
    }

    @GetMapping("/overview")
    @PreAuthorize("hasAuthority('BILLING_MANAGE')")
    ApiResponse<Overview> overview(@AuthenticationPrincipal AuthenticatedUser user) {
        return ApiResponse.ok(billing.overview(user.actor()));
    }

    @PutMapping("/subscription")
    @PreAuthorize("hasAuthority('BILLING_MANAGE')")
    ApiResponse<Overview> changePlan(@AuthenticationPrincipal AuthenticatedUser user,
                                     @Valid @RequestBody ChangePlanRequest request, HttpServletRequest http) {
        return ApiResponse.ok(billing.changePlan(user.actor(), request.planCode(), context(http)));
    }

    @GetMapping("/statements")
    @PreAuthorize("hasAuthority('BILLING_MANAGE')")
    ApiResponse<List<Statement>> history(@AuthenticationPrincipal AuthenticatedUser user) {
        return ApiResponse.ok(billing.history(user.actor()));
    }

    @GetMapping("/statements/{month}")
    @PreAuthorize("hasAuthority('BILLING_MANAGE')")
    ApiResponse<Statement> statement(@AuthenticationPrincipal AuthenticatedUser user,
                                     @PathVariable @DateTimeFormat(pattern = "yyyy-MM") YearMonth month) {
        return ApiResponse.ok(billing.statement(user.actor(), month));
    }

    @GetMapping(value = "/statements/{month}/export", produces = "text/csv")
    @PreAuthorize("hasAuthority('BILLING_MANAGE')")
    void export(@AuthenticationPrincipal AuthenticatedUser user,
                @PathVariable @DateTimeFormat(pattern = "yyyy-MM") YearMonth month,
                HttpServletRequest http, HttpServletResponse response) {
        Statement s = billing.statement(user.actor(), month);
        billing.recordStatementExport(user.actor(), month, context(http));
        try (CsvWriter csv = CsvWriter.attachment(response, "payops360-statement-" + month + ".csv")) {
            csv.row(List.of("period", "plan", "status", "line", "quantity", "unit_price", "amount", "currency"));
            String status = s.frozen() ? "FINAL" : "TO_DATE";
            for (Statement.Line line : s.lines()) {
                csv.row(List.of(s.period(), s.planCode(), status, line.code(), line.quantity(),
                        decimal(line.unitPriceMinor()), decimal(line.amountMinor()), s.currency()));
            }
            csv.row(List.of(s.period(), s.planCode(), status, "SUBTOTAL", "", "", decimal(s.subtotalMinor()), s.currency()));
            csv.row(List.of(s.period(), s.planCode(), status, "VAT_15_PERCENT", "", "", decimal(s.vatMinor()), s.currency()));
            csv.row(List.of(s.period(), s.planCode(), status, "TOTAL", "", "", decimal(s.totalMinor()), s.currency()));
            csv.row(List.of(s.period(), s.planCode(), status, "USAGE_PAYMENTS", s.usage().payments(), "", "", ""));
            csv.row(List.of(s.period(), s.planCode(), status, "USAGE_AI_TOKENS", s.usage().aiTokens(), "", "", ""));
            csv.row(List.of(s.period(), s.planCode(), status, "USAGE_SEATS", s.usage().seats(), "", "", ""));
        }
    }

    private static String decimal(long minor) {
        return BigDecimal.valueOf(minor, 2).toPlainString();
    }

    private static RequestContext context(HttpServletRequest request) {
        ClientInfo info = ClientInfo.from(request);
        return new RequestContext(info.ipAddress(), info.userAgent());
    }

    record ChangePlanRequest(@NotBlank @Size(max = 20) String planCode) {
    }
}
