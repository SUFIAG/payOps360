package com.payops.aml.adapter.input.web;

import com.payops.aml.application.port.input.AmlCaseUseCase;
import com.payops.aml.application.port.input.AmlCaseUseCase.CaseDetail;
import com.payops.aml.application.port.input.AmlCaseUseCase.CaseFilter;
import com.payops.aml.application.port.input.AmlCaseUseCase.CaseSummary;
import com.payops.aml.application.port.input.AmlCaseUseCase.Kpis;
import com.payops.aml.application.port.input.AmlRuleUseCase;
import com.payops.aml.domain.AmlAlert;
import com.payops.aml.domain.AmlCase;
import com.payops.aml.domain.AmlCaseEvent;
import com.payops.aml.domain.AmlCaseStatus;
import com.payops.aml.domain.AmlFourEyesRequiredException;
import com.payops.aml.domain.AmlRuleConfig;
import com.payops.aml.domain.AmlRuleType;
import com.payops.aml.domain.HighRiskJurisdictions;
import com.payops.aml.domain.MonitoredPayment;
import com.payops.shared.adapter.web.ApiError;
import com.payops.shared.adapter.web.ApiResponse;
import com.payops.shared.adapter.web.AuthenticatedUser;
import com.payops.shared.adapter.web.ClientInfo;
import com.payops.shared.adapter.web.CorrelationIdFilter;
import com.payops.shared.adapter.web.PageResponse;
import com.payops.shared.application.RequestContext;
import com.payops.shared.domain.PageQuery;
import com.payops.shared.domain.Severity;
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
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** AML transaction monitoring: case queue, investigation workflow, STR filing and rule settings. */
@Tag(name = "AML monitoring")
@Validated
@RestController
@RequestMapping("/api/v1/aml")
@RequiredArgsConstructor
class AmlController {

    private final AmlCaseUseCase cases;
    private final AmlRuleUseCase rules;
    private final com.payops.aml.application.port.input.GoAmlUseCase goAml;

    @GetMapping("/cases")
    @PreAuthorize("hasAuthority('AML_REVIEW')")
    ApiResponse<PageResponse<CaseSummaryResponse>> search(@AuthenticationPrincipal AuthenticatedUser user,
                                                          @RequestParam(required = false) AmlCaseStatus status,
                                                          @RequestParam(required = false) Severity severity,
                                                          @RequestParam(required = false) @Size(max = 100) String customerRef,
                                                          @RequestParam(defaultValue = "false") boolean assignedToMe,
                                                          @RequestParam(defaultValue = "false") boolean overdue,
                                                          @RequestParam(defaultValue = "0") @Min(0) int page,
                                                          @RequestParam(defaultValue = "25") @Min(1) @Max(100) int size) {
        CaseFilter filter = new CaseFilter(status, severity, customerRef, assignedToMe, user.actor().userId(), overdue);
        return ApiResponse.ok(PageResponse.from(cases.search(user.organizationId(), filter, PageQuery.of(page, size)),
                CaseSummaryResponse::of));
    }

    @GetMapping("/kpis")
    @PreAuthorize("hasAuthority('AML_REVIEW')")
    ApiResponse<Kpis> kpis(@AuthenticationPrincipal AuthenticatedUser user) {
        return ApiResponse.ok(cases.kpis(user.organizationId()));
    }

    @GetMapping("/cases/{id}")
    @PreAuthorize("hasAuthority('AML_REVIEW')")
    ApiResponse<CaseDetailResponse> get(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable long id) {
        return ApiResponse.ok(CaseDetailResponse.of(cases.get(user.organizationId(), id)));
    }

    @PostMapping("/cases/{id}/transition")
    @PreAuthorize("hasAuthority('AML_REVIEW')")
    ApiResponse<CaseDetailResponse> transition(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable long id,
                                               @Valid @RequestBody TransitionRequest request, HttpServletRequest http) {
        return ApiResponse.ok(CaseDetailResponse.of(cases.transition(user.actor(), id, request.status(),
                request.note(), request.version(), context(http))));
    }

    @PostMapping("/cases/{id}/report")
    @PreAuthorize("hasAuthority('AML_REVIEW')")
    ApiResponse<CaseDetailResponse> report(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable long id,
                                           @Valid @RequestBody ReportRequest request, HttpServletRequest http) {
        return ApiResponse.ok(CaseDetailResponse.of(cases.fileReport(user.actor(), id, request.strReference(),
                request.filedAt(), request.note(), request.version(), context(http))));
    }

    @PostMapping("/cases/{id}/assign")
    @PreAuthorize("hasAuthority('AML_REVIEW')")
    ApiResponse<CaseDetailResponse> assign(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable long id,
                                           @Valid @RequestBody AssignRequest request, HttpServletRequest http) {
        return ApiResponse.ok(CaseDetailResponse.of(cases.assign(user.actor(), id, request.assigneeEmail(),
                context(http))));
    }

    @PostMapping("/cases/{id}/notes")
    @PreAuthorize("hasAuthority('AML_REVIEW')")
    ApiResponse<CaseDetailResponse> note(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable long id,
                                         @Valid @RequestBody NoteRequest request, HttpServletRequest http) {
        return ApiResponse.ok(CaseDetailResponse.of(cases.addNote(user.actor(), id, request.note(), context(http))));
    }

    /** STR draft: {@code format=xml} (goAML-style, default) or {@code csv}. */
    @GetMapping("/cases/{id}/str")
    @PreAuthorize("hasAuthority('AML_REVIEW')")
    ResponseEntity<byte[]> exportStr(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable long id,
                                     @RequestParam(defaultValue = "XML") AmlCaseUseCase.ExportFormat format,
                                     HttpServletRequest http) {
        AmlCaseUseCase.StrExport export = cases.exportStr(user.actor(), id, format, context(http));
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(export.contentType()
                        + (export.contentType().startsWith("text/") ? ";charset=UTF-8" : "")))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(export.fileName())
                        .build().toString())
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(export.content());
    }

    @GetMapping("/rules")
    @PreAuthorize("hasAuthority('AML_REVIEW')")
    ApiResponse<RulesResponse> rules(@AuthenticationPrincipal AuthenticatedUser user) {
        return ApiResponse.ok(new RulesResponse(rules.rules(user.organizationId()).stream().map(RuleResponse::of)
                .toList(), HighRiskJurisdictions.SOURCE));
    }

    @PutMapping("/rules/{type}")
    @PreAuthorize("hasAuthority('AML_REVIEW')")
    ApiResponse<RuleResponse> updateRule(@AuthenticationPrincipal AuthenticatedUser user,
                                         @PathVariable AmlRuleType type,
                                         @Valid @RequestBody RuleRequest request, HttpServletRequest http) {
        AmlRuleConfig config = new AmlRuleConfig(type, request.enabled(), request.amountThreshold(),
                request.windowHours(), request.countThreshold(), request.dormantDays(),
                request.countries() == null ? Set.of() : Set.copyOf(request.countries()));
        return ApiResponse.ok(RuleResponse.of(rules.update(user.actor(), config, context(http))));
    }

    @DeleteMapping("/rules/{type}")
    @PreAuthorize("hasAuthority('AML_REVIEW')")
    ApiResponse<RuleResponse> resetRule(@AuthenticationPrincipal AuthenticatedUser user,
                                        @PathVariable AmlRuleType type, HttpServletRequest http) {
        return ApiResponse.ok(RuleResponse.of(rules.reset(user.actor(), type, context(http))));
    }

    /** Four-eyes violations are an authorisation failure, not a validation error. */
    @ExceptionHandler(AmlFourEyesRequiredException.class)
    ResponseEntity<ApiResponse<Void>> fourEyes(AmlFourEyesRequiredException ex) {
        return ResponseEntity.status(HttpStatus.FORBIDDEN).body(ApiResponse.fail(new ApiError(ex.code(),
                ex.getMessage(), null, MDC.get(CorrelationIdFilter.MDC_KEY))));
    }

    // --------------------------------------------------------------- goAML

    @GetMapping("/goaml/settings")
    @PreAuthorize("hasAuthority('AML_REVIEW')")
    ApiResponse<com.payops.aml.application.port.input.GoAmlUseCase.SettingsView> goAmlSettings(
            @AuthenticationPrincipal AuthenticatedUser user) {
        return ApiResponse.ok(goAml.settings(user.organizationId()));
    }

    @PutMapping("/goaml/settings")
    @PreAuthorize("hasAuthority('AML_REVIEW')")
    ApiResponse<com.payops.aml.application.port.input.GoAmlUseCase.SettingsView> updateGoAmlSettings(
            @AuthenticationPrincipal AuthenticatedUser user,
            @RequestBody com.payops.aml.application.port.input.GoAmlUseCase.SettingsCommand request,
            HttpServletRequest http) {
        return ApiResponse.ok(goAml.update(user.actor(), request, context(http)));
    }

    @GetMapping("/cases/{id}/str/readiness")
    @PreAuthorize("hasAuthority('AML_REVIEW')")
    ApiResponse<com.payops.aml.application.port.input.GoAmlUseCase.Readiness> strReadiness(
            @AuthenticationPrincipal AuthenticatedUser user, @PathVariable long id) {
        return ApiResponse.ok(goAml.readiness(user.organizationId(), id));
    }

    @PostMapping("/cases/{id}/str/submit")
    @PreAuthorize("hasAuthority('AML_REVIEW')")
    ApiResponse<com.payops.aml.application.port.input.GoAmlUseCase.SubmissionView> submitStr(
            @AuthenticationPrincipal AuthenticatedUser user, @PathVariable long id, HttpServletRequest http) {
        return ApiResponse.ok(goAml.submit(user.actor(), id, context(http)));
    }

    @GetMapping("/cases/{id}/str/submissions")
    @PreAuthorize("hasAuthority('AML_REVIEW')")
    ApiResponse<List<com.payops.aml.application.port.output.GoAmlRepository.Submission>> strSubmissions(
            @AuthenticationPrincipal AuthenticatedUser user, @PathVariable long id) {
        return ApiResponse.ok(goAml.submissions(user.organizationId(), id));
    }

    private static RequestContext context(HttpServletRequest request) {
        ClientInfo info = ClientInfo.from(request);
        return new RequestContext(info.ipAddress(), info.userAgent());
    }

    // ------------------------------------------------------------------------ DTOs

    record TransitionRequest(@NotNull AmlCaseStatus status, @Size(max = 2000) String note, Long version) {
    }

    record ReportRequest(@NotBlank @Size(max = 100) String strReference, @NotNull Instant filedAt,
                         @Size(max = 2000) String note, Long version) {
    }

    record AssignRequest(@Size(max = 320) String assigneeEmail) {
    }

    record NoteRequest(@NotBlank @Size(max = 2000) String note) {
    }

    record RuleRequest(boolean enabled, BigDecimal amountThreshold, Integer windowHours, Integer countThreshold,
                       Integer dormantDays, @Size(max = 250) List<@Size(max = 2) String> countries) {
    }

    record CaseResponse(long id, String reference, String customerRef, AmlCaseStatus status, Severity severity,
                        Long assigneeUserId, String assigneeEmail, Instant slaDueAt, String escalatedByEmail,
                        Instant escalatedAt, String strReference, Instant strFiledAt, String closedByEmail,
                        Instant closedAt, Instant createdAt, Instant updatedAt, long version) {

        static CaseResponse of(AmlCase c) {
            return new CaseResponse(c.id(), c.reference(), c.customerRef(), c.status(), c.severity(),
                    c.assigneeUserId(), c.assigneeEmail(), c.slaDueAt(), c.escalatedByEmail(), c.escalatedAt(),
                    c.strReference(), c.strFiledAt(), c.closedByEmail(), c.closedAt(), c.createdAt(), c.updatedAt(),
                    c.version());
        }
    }

    record CaseSummaryResponse(CaseResponse amlCase, int alertCount, List<String> rules, Instant lastAlertAt,
                               boolean overdue) {

        static CaseSummaryResponse of(CaseSummary s) {
            return new CaseSummaryResponse(CaseResponse.of(s.amlCase()), s.alertCount(), s.rules(), s.lastAlertAt(),
                    s.overdue());
        }
    }

    record AlertResponse(long id, String paymentReference, AmlRuleType rule, Severity severity, String reason,
                         List<String> relatedReferences, Map<String, String> facts, BigDecimal amountSar,
                         Instant observedAt, Instant createdAt) {

        static AlertResponse of(AmlAlert a) {
            return new AlertResponse(a.id(), a.paymentReference(), a.rule(), a.severity(), a.reason(),
                    a.relatedReferences(), a.facts(), a.amountSar(), a.observedAt(), a.createdAt());
        }
    }

    record TransactionResponse(String reference, BigDecimal amount, String currency, BigDecimal amountSar,
                               String country, String status, String screeningStatus, Instant createdAt,
                               Instant statusChangedAt) {

        static TransactionResponse of(MonitoredPayment p) {
            return new TransactionResponse(p.reference(), p.amount(), p.currency(), p.amountSar(), p.country(),
                    p.status().name(), p.screeningStatus() == null ? null : p.screeningStatus().name(), p.createdAt(),
                    p.statusChangedAt());
        }
    }

    record EventResponse(long id, AmlCaseEvent.Type type, AmlCaseStatus fromStatus, AmlCaseStatus toStatus,
                         String note, String actorEmail, Instant createdAt) {

        static EventResponse of(AmlCaseEvent e) {
            return new EventResponse(e.id(), e.type(), e.fromStatus(), e.toStatus(), e.note(), e.actorEmail(),
                    e.createdAt());
        }
    }

    record CaseDetailResponse(CaseResponse amlCase, boolean overdue, List<AlertResponse> alerts,
                              List<TransactionResponse> transactions, List<EventResponse> events,
                              List<AmlCaseStatus> allowedTransitions) {

        static CaseDetailResponse of(CaseDetail d) {
            AmlCaseStatus status = d.amlCase().status();
            List<AmlCaseStatus> allowed = java.util.Arrays.stream(AmlCaseStatus.values())
                    .filter(status::canTransitionTo).toList();
            return new CaseDetailResponse(CaseResponse.of(d.amlCase()), d.overdue(),
                    d.alerts().stream().map(AlertResponse::of).toList(),
                    d.transactions().stream().map(TransactionResponse::of).toList(),
                    d.events().stream().map(EventResponse::of).toList(), allowed);
        }
    }

    record RuleResponse(AmlRuleType type, boolean enabled, Severity severity, Set<AmlRuleType.Param> params,
                        BigDecimal amountThreshold, Integer windowHours, Integer countThreshold, Integer dormantDays,
                        List<String> countries, boolean custom, String updatedBy, Instant updatedAt,
                        RuleDefaults defaults) {

        static RuleResponse of(AmlRuleUseCase.RuleSetting s) {
            AmlRuleConfig c = s.config();
            AmlRuleConfig d = s.defaults();
            return new RuleResponse(c.type(), c.enabled(), c.type().severity(), c.type().params(),
                    c.amountThreshold(), c.windowHours(), c.countThreshold(), c.dormantDays(),
                    c.countries().stream().sorted().toList(), s.custom(), s.updatedBy(), s.updatedAt(),
                    new RuleDefaults(d.amountThreshold(), d.windowHours(), d.countThreshold(), d.dormantDays(),
                            d.countries().stream().sorted().toList()));
        }
    }

    record RuleDefaults(BigDecimal amountThreshold, Integer windowHours, Integer countThreshold, Integer dormantDays,
                        List<String> countries) {
    }

    record RulesResponse(List<RuleResponse> rules, String jurisdictionSource) {
    }
}
