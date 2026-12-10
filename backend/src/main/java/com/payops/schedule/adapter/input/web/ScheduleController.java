package com.payops.schedule.adapter.input.web;

import com.payops.payment.domain.PaymentMethod;
import com.payops.schedule.application.port.input.ScheduleUseCase;
import com.payops.schedule.domain.Frequency;
import com.payops.schedule.domain.PaymentSchedule;
import com.payops.schedule.domain.RunStatus;
import com.payops.schedule.domain.RunTrigger;
import com.payops.schedule.domain.ScheduleRun;
import com.payops.schedule.domain.ScheduleStatus;
import com.payops.shared.adapter.web.ApiResponse;
import com.payops.shared.adapter.web.AuthenticatedUser;
import com.payops.shared.adapter.web.ClientInfo;
import com.payops.shared.adapter.web.PageResponse;
import com.payops.shared.application.RequestContext;
import com.payops.shared.domain.PageQuery;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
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
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.Month;
import java.util.List;

/**
 * Scheduled and recurring payments. Times of day are local to the schedule's time zone
 * (the organisation's by default); instants are UTC.
 */
@Tag(name = "Scheduled payments")
@Validated
@RestController
@RequestMapping("/api/v1/schedules")
@RequiredArgsConstructor
class ScheduleController {

    private final ScheduleUseCase schedules;

    @GetMapping
    @PreAuthorize("hasAuthority('PAYMENT_READ')")
    ApiResponse<PageResponse<ScheduleResponse>> search(@AuthenticationPrincipal AuthenticatedUser user,
                                                       @RequestParam(required = false) ScheduleStatus status,
                                                       @RequestParam(defaultValue = "0") @Min(0) int page,
                                                       @RequestParam(defaultValue = "25") @Min(1) @Max(100) int size) {
        return ApiResponse.ok(PageResponse.from(schedules.search(user.organizationId(), status,
                PageQuery.of(page, size)), ScheduleResponse::summary));
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('PAYMENT_READ')")
    ApiResponse<ScheduleResponse> get(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable long id) {
        return ApiResponse.ok(ScheduleResponse.detail(schedules.get(user.organizationId(), id)));
    }

    @GetMapping("/{id}/runs")
    @PreAuthorize("hasAuthority('PAYMENT_READ')")
    ApiResponse<PageResponse<RunResponse>> runs(@AuthenticationPrincipal AuthenticatedUser user,
                                                @PathVariable long id,
                                                @RequestParam(defaultValue = "0") @Min(0) int page,
                                                @RequestParam(defaultValue = "25") @Min(1) @Max(100) int size) {
        return ApiResponse.ok(PageResponse.from(schedules.runs(user.organizationId(), id, PageQuery.of(page, size)),
                RunResponse::of));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('SCHEDULE_MANAGE')")
    ApiResponse<ScheduleResponse> create(@AuthenticationPrincipal AuthenticatedUser user,
                                         @Valid @RequestBody CreateRequest request, HttpServletRequest http) {
        return ApiResponse.ok(ScheduleResponse.detail(schedules.create(user.actor(), new ScheduleUseCase.CreateCommand(
                request.name(), request.amount(), request.currency(), request.method(), request.providerCode(),
                request.customerRef(), request.description(), request.country(), request.rule().toCommand(),
                request.maxOccurrences()), context(http))));
    }

    @PostMapping("/preview")
    @PreAuthorize("hasAuthority('SCHEDULE_MANAGE')")
    ApiResponse<ScheduleUseCase.Preview> preview(@AuthenticationPrincipal AuthenticatedUser user,
                                                 @Valid @RequestBody PreviewRequest request) {
        return ApiResponse.ok(schedules.preview(user.organizationId(), request.rule().toCommand(),
                request.maxOccurrences()));
    }

    @PostMapping("/{id}/pause")
    @PreAuthorize("hasAuthority('SCHEDULE_MANAGE')")
    ApiResponse<ScheduleResponse> pause(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable long id,
                                        @Valid @RequestBody(required = false) PauseRequest request,
                                        HttpServletRequest http) {
        return ApiResponse.ok(ScheduleResponse.detail(schedules.pause(user.actor(), id,
                request == null ? null : request.reason(), context(http))));
    }

    @PostMapping("/{id}/resume")
    @PreAuthorize("hasAuthority('SCHEDULE_MANAGE')")
    ApiResponse<ScheduleResponse> resume(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable long id,
                                         HttpServletRequest http) {
        return ApiResponse.ok(ScheduleResponse.detail(schedules.resume(user.actor(), id, context(http))));
    }

    @PostMapping("/{id}/cancel")
    @PreAuthorize("hasAuthority('SCHEDULE_MANAGE')")
    ApiResponse<ScheduleResponse> cancel(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable long id,
                                         HttpServletRequest http) {
        return ApiResponse.ok(ScheduleResponse.detail(schedules.cancel(user.actor(), id, context(http))));
    }

    @PostMapping("/{id}/run-now")
    @PreAuthorize("hasAuthority('SCHEDULE_MANAGE')")
    ApiResponse<RunResponse> runNow(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable long id,
                                    HttpServletRequest http) {
        return ApiResponse.ok(RunResponse.of(schedules.runNow(user.actor(), id, context(http))));
    }

    private static RequestContext context(HttpServletRequest request) {
        ClientInfo info = ClientInfo.from(request);
        return new RequestContext(info.ipAddress(), info.userAgent());
    }

    /** {@code timeOfDay} as HH:mm; {@code timeZone} optional (organisation zone by default). */
    record RuleRequest(@NotNull Frequency frequency, DayOfWeek dayOfWeek, @Min(1) @Max(31) Integer dayOfMonth,
                       Month monthOfYear, @NotNull LocalDate startDate, LocalDate endDate,
                       @NotNull LocalTime timeOfDay, @Size(max = 64) String timeZone) {

        ScheduleUseCase.RuleCommand toCommand() {
            return new ScheduleUseCase.RuleCommand(frequency, dayOfWeek, dayOfMonth, monthOfYear, startDate, endDate,
                    timeOfDay, timeZone);
        }
    }

    record CreateRequest(@NotBlank @Size(max = 120) String name,
                         @NotNull @DecimalMin(value = "0", inclusive = false) BigDecimal amount,
                         @Size(min = 3, max = 3) String currency, @NotNull PaymentMethod method,
                         @NotBlank @Size(max = 50) String providerCode, @NotBlank @Size(max = 100) String customerRef,
                         @Size(max = 500) String description, @Size(min = 2, max = 2) String country,
                         @NotNull @Valid RuleRequest rule, @Min(1) @Max(100000) Integer maxOccurrences) {
    }

    record PreviewRequest(@NotNull @Valid RuleRequest rule, @Min(1) @Max(100000) Integer maxOccurrences) {
    }

    record PauseRequest(@Size(max = 500) String reason) {
    }

    record RuleView(Frequency frequency, DayOfWeek dayOfWeek, Integer dayOfMonth, Month monthOfYear,
                    LocalDate startDate, LocalDate endDate, String timeOfDay, String timeZone) {
    }

    /** {@code upcoming} (next five occurrences) is only filled on the detail endpoints. */
    record ScheduleResponse(long id, String name, BigDecimal amount, String currency, PaymentMethod method,
                            String providerCode, String customerRef, String description, String country,
                            RuleView rule, Integer maxOccurrences, ScheduleStatus status, Instant nextRunAt,
                            Instant lastRunAt, int occurrencesRun, int consecutiveFailures, String pauseReason,
                            String createdByEmail, Instant createdAt, Instant updatedAt, List<Instant> upcoming) {

        static ScheduleResponse summary(PaymentSchedule s) {
            return of(s, List.of());
        }

        static ScheduleResponse detail(PaymentSchedule s) {
            return of(s, s.upcoming());
        }

        private static ScheduleResponse of(PaymentSchedule s, List<Instant> upcoming) {
            var r = s.recurrence();
            var t = s.template();
            return new ScheduleResponse(s.id(), s.name(), t.amount(), t.currency(), t.method(), t.providerCode(),
                    t.customerRef(), t.description(), t.country(),
                    new RuleView(r.frequency(), r.dayOfWeek(), r.dayOfMonth(), r.monthOfYear(), r.startDate(),
                            r.endDate(), r.timeOfDay().toString(), r.zone().getId()),
                    s.maxOccurrences(), s.status(), s.nextRunAt(), s.lastRunAt(), s.occurrencesRun(),
                    s.consecutiveFailures(), s.pauseReason(), s.createdByEmail(), s.createdAt(), s.updatedAt(),
                    upcoming);
        }
    }

    record RunResponse(long id, long scheduleId, Instant occurrenceAt, RunStatus status, RunTrigger trigger,
                       String paymentReference, String error, Instant createdAt, Instant finishedAt) {

        static RunResponse of(ScheduleRun r) {
            return new RunResponse(r.id(), r.scheduleId(), r.occurrenceAt(), r.status(), r.trigger(),
                    r.paymentReference(), r.error(), r.createdAt(), r.finishedAt());
        }
    }
}
