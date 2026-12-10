package com.payops.ledger.adapter.input.web;

import com.payops.ledger.application.port.input.LedgerCommandUseCase;
import com.payops.ledger.application.port.input.LedgerQueryUseCase;
import com.payops.ledger.application.port.input.LedgerQueryUseCase.EntryFilter;
import com.payops.ledger.application.port.input.LedgerQueryUseCase.PeriodLock;
import com.payops.ledger.domain.AccountType;
import com.payops.ledger.domain.EntryKind;
import com.payops.ledger.domain.JournalEntry;
import com.payops.ledger.domain.JournalLine;
import com.payops.ledger.domain.LedgerAccount;
import com.payops.ledger.domain.PostedEntry;
import com.payops.ledger.domain.TrialBalance;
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
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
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
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/** Double-entry ledger: chart of accounts, journal, trial balance and period lock. */
@Tag(name = "Ledger")
@Validated
@RestController
@RequestMapping("/api/v1/ledger")
@RequiredArgsConstructor
class LedgerController {

    private final LedgerQueryUseCase queries;
    private final LedgerCommandUseCase commands;

    @GetMapping("/accounts")
    @PreAuthorize("hasAuthority('LEDGER_READ')")
    ApiResponse<List<LedgerAccount>> accounts(@AuthenticationPrincipal AuthenticatedUser user) {
        return ApiResponse.ok(queries.accounts(user.organizationId()));
    }

    @PostMapping("/accounts")
    @PreAuthorize("hasAuthority('LEDGER_MANAGE')")
    @ResponseStatus(HttpStatus.CREATED)
    ApiResponse<LedgerAccount> createAccount(@AuthenticationPrincipal AuthenticatedUser user,
                                             @Valid @RequestBody AccountRequest request, HttpServletRequest http) {
        return ApiResponse.ok(commands.createAccount(user.actor(), request.code(), request.name(), request.type(),
                context(http)));
    }

    @GetMapping("/trial-balance")
    @PreAuthorize("hasAuthority('LEDGER_READ')")
    ApiResponse<TrialBalance> trialBalance(@AuthenticationPrincipal AuthenticatedUser user,
                                           @RequestParam(required = false) Instant asOf,
                                           @RequestParam(required = false) @Size(max = 3) String currency) {
        return ApiResponse.ok(queries.trialBalance(user.organizationId(), asOf, currency));
    }

    @GetMapping("/entries")
    @PreAuthorize("hasAuthority('LEDGER_READ')")
    ApiResponse<PageResponse<PostedEntry>> entries(@AuthenticationPrincipal AuthenticatedUser user,
                                                   @RequestParam(required = false) EntryKind kind,
                                                   @RequestParam(required = false) @Size(max = 20) String account,
                                                   @RequestParam(required = false) @Size(max = 3) String currency,
                                                   @RequestParam(required = false) @Size(max = 60) String sourceRef,
                                                   @RequestParam(required = false) Instant from,
                                                   @RequestParam(required = false) Instant to,
                                                   @RequestParam(defaultValue = "0") @Min(0) int page,
                                                   @RequestParam(defaultValue = "25") @Min(1) @Max(100) int size) {
        return ApiResponse.ok(PageResponse.from(queries.entries(user.organizationId(),
                new EntryFilter(kind, account, currency, sourceRef, from, to), PageQuery.of(page, size)), e -> e));
    }

    @GetMapping("/entries/{id}")
    @PreAuthorize("hasAuthority('LEDGER_READ')")
    ApiResponse<PostedEntry> entry(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable long id) {
        return ApiResponse.ok(queries.entry(user.organizationId(), id));
    }

    @PostMapping("/entries")
    @PreAuthorize("hasAuthority('LEDGER_MANAGE')")
    @ResponseStatus(HttpStatus.CREATED)
    ApiResponse<PostedEntry> post(@AuthenticationPrincipal AuthenticatedUser user,
                                  @Valid @RequestBody ManualEntryRequest request, HttpServletRequest http) {
        List<JournalLine> lines = request.lines().stream()
                .map(l -> new JournalLine(l.account(), l.currency(), l.debit(), l.credit())).toList();
        return ApiResponse.ok(commands.postManual(user.actor(), request.description(), request.effectiveAt(), lines,
                context(http)));
    }

    @PostMapping("/entries/{id}/reverse")
    @PreAuthorize("hasAuthority('LEDGER_MANAGE')")
    @ResponseStatus(HttpStatus.CREATED)
    ApiResponse<PostedEntry> reverse(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable long id,
                                     @Valid @RequestBody ReverseRequest request, HttpServletRequest http) {
        return ApiResponse.ok(commands.reverse(user.actor(), id, request.reason(), context(http)));
    }

    @GetMapping("/period-lock")
    @PreAuthorize("hasAuthority('LEDGER_READ')")
    ApiResponse<PeriodLock> periodLock(@AuthenticationPrincipal AuthenticatedUser user) {
        return ApiResponse.ok(queries.periodLock(user.organizationId()).orElse(null));
    }

    @PutMapping("/period-lock")
    @PreAuthorize("hasAuthority('LEDGER_MANAGE')")
    ApiResponse<PeriodLock> lock(@AuthenticationPrincipal AuthenticatedUser user,
                                 @Valid @RequestBody LockRequest request, HttpServletRequest http) {
        return ApiResponse.ok(commands.lockPeriod(user.actor(), request.lockedThrough(), context(http)));
    }

    private static RequestContext context(HttpServletRequest request) {
        ClientInfo info = ClientInfo.from(request);
        return new RequestContext(info.ipAddress(), info.userAgent());
    }

    record AccountRequest(@NotBlank @Size(max = 20) String code, @NotBlank @Size(max = 120) String name,
                          @NotNull AccountType type) {
    }

    record LineRequest(@NotBlank @Size(max = 20) String account, @NotBlank @Size(min = 3, max = 3) String currency,
                       BigDecimal debit, BigDecimal credit) {
    }

    record ManualEntryRequest(@NotBlank @Size(max = 300) String description, Instant effectiveAt,
                              @NotEmpty @Size(max = JournalEntry.MAX_LINES) List<@Valid LineRequest> lines) {
    }

    record ReverseRequest(@NotBlank @Size(max = 300) String reason) {
    }

    record LockRequest(@NotNull LocalDate lockedThrough) {
    }
}
