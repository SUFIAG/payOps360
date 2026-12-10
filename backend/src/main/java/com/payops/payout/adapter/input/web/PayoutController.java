package com.payops.payout.adapter.input.web;

import com.payops.payout.application.port.input.PayoutBatchUseCase;
import com.payops.payout.application.port.input.PayoutBatchUseCase.BatchDetail;
import com.payops.payout.application.port.input.PayoutBatchUseCase.BatchSummary;
import com.payops.payout.application.port.input.PayoutBatchUseCase.CsvPreview;
import com.payops.payout.application.port.input.PayoutBatchUseCase.Kpis;
import com.payops.payout.application.port.input.PayoutBatchUseCase.PreviewRow;
import com.payops.payout.domain.FourEyesRequiredException;
import com.payops.payout.domain.PayoutBatch;
import com.payops.payout.domain.PayoutBatchStatus;
import com.payops.payout.domain.PayoutItem;
import com.payops.payout.domain.PayoutItemStatus;
import com.payops.payout.domain.PayoutLine;
import com.payops.payout.domain.PayoutSettings;
import com.payops.payout.domain.PayoutSource;
import com.payops.payout.domain.PayoutValidationException;
import com.payops.payout.domain.RowError;
import com.payops.shared.adapter.web.ApiError;
import com.payops.shared.adapter.web.ApiResponse;
import com.payops.shared.adapter.web.AuthenticatedUser;
import com.payops.shared.adapter.web.ClientInfo;
import com.payops.shared.adapter.web.CorrelationIdFilter;
import com.payops.shared.adapter.web.PageResponse;
import com.payops.shared.application.RequestContext;
import com.payops.shared.domain.DomainException;
import com.payops.shared.domain.PageQuery;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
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
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Payout batches (maker-checker). Makers hold PAYOUT_REQUEST, checkers PAYOUT_APPROVE; either may
 * read. Amounts are decimals in the item currency.
 */
@Tag(name = "Payouts")
@Validated
@RestController
@RequestMapping("/api/v1/payouts")
@RequiredArgsConstructor
class PayoutController {

    private static final String READ = "hasAnyAuthority('PAYOUT_REQUEST','PAYOUT_APPROVE')";
    private static final Set<String> CSV_TYPES = Set.of("text/csv", "text/plain", "application/csv",
            "application/vnd.ms-excel", "application/octet-stream");

    private final PayoutBatchUseCase payouts;
    private final com.payops.payout.application.port.input.BankRailUseCase bankRail;
    private final Clock clock;

    @GetMapping("/batches")
    @PreAuthorize(READ)
    ApiResponse<PageResponse<BatchResponse>> search(@AuthenticationPrincipal AuthenticatedUser user,
                                                    @RequestParam(required = false) PayoutBatchStatus status,
                                                    @RequestParam(defaultValue = "0") @Min(0) int page,
                                                    @RequestParam(defaultValue = "25") @Min(1) @Max(100) int size) {
        return ApiResponse.ok(PageResponse.from(payouts.search(user.organizationId(), status,
                PageQuery.of(page, size)), BatchResponse::of));
    }

    @GetMapping("/kpis")
    @PreAuthorize(READ)
    ApiResponse<Kpis> kpis(@AuthenticationPrincipal AuthenticatedUser user) {
        return ApiResponse.ok(payouts.kpis(user.organizationId()));
    }

    @GetMapping("/batches/{id}")
    @PreAuthorize(READ)
    ApiResponse<BatchDetailResponse> get(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable long id) {
        return ApiResponse.ok(BatchDetailResponse.of(payouts.get(user.organizationId(), id)));
    }

    @PostMapping("/batches")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('PAYOUT_REQUEST')")
    ApiResponse<BatchResponse> create(@AuthenticationPrincipal AuthenticatedUser user,
                                      @Valid @RequestBody CreateBatchRequest request, HttpServletRequest http) {
        List<PayoutLine> lines = new java.util.ArrayList<>();
        for (int i = 0; i < request.items().size(); i++) {
            lines.add(request.items().get(i).toLine(i + 1));
        }
        PayoutBatch batch = payouts.create(user.actor(), new PayoutBatchUseCase.CreateCommand(request.name(), lines,
                Boolean.TRUE.equals(request.submit()), PayoutSource.API), context(http));
        return ApiResponse.ok(BatchResponse.of(batch, Map.of()));
    }

    @PostMapping("/single")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('PAYOUT_REQUEST')")
    ApiResponse<BatchResponse> single(@AuthenticationPrincipal AuthenticatedUser user,
                                      @Valid @RequestBody ItemRequest request, HttpServletRequest http) {
        return ApiResponse.ok(BatchResponse.of(payouts.createSingle(user.actor(), request.toLine(1), context(http)),
                Map.of()));
    }

    @PostMapping(path = "/batches/csv/preview", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasAuthority('PAYOUT_REQUEST')")
    ApiResponse<PreviewResponse> preview(@AuthenticationPrincipal AuthenticatedUser user,
                                         @RequestPart("file") MultipartFile file) {
        return ApiResponse.ok(PreviewResponse.of(payouts.previewCsv(user.actor(), read(file))));
    }

    @PostMapping(path = "/batches/csv", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('PAYOUT_REQUEST')")
    ApiResponse<BatchResponse> createFromCsv(@AuthenticationPrincipal AuthenticatedUser user,
                                             @RequestPart("file") MultipartFile file,
                                             @RequestParam(required = false) @Size(max = 140) String name,
                                             @RequestParam(defaultValue = "false") boolean submit,
                                             HttpServletRequest http) {
        return ApiResponse.ok(BatchResponse.of(payouts.createFromCsv(user.actor(), name, read(file), submit,
                context(http)), Map.of()));
    }

    @PostMapping("/batches/{id}/submit")
    @PreAuthorize("hasAuthority('PAYOUT_REQUEST')")
    ApiResponse<BatchResponse> submit(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable long id,
                                      HttpServletRequest http) {
        return ApiResponse.ok(BatchResponse.of(payouts.submit(user.actor(), id, context(http)), Map.of()));
    }

    @PostMapping("/batches/{id}/approve")
    @PreAuthorize("hasAuthority('PAYOUT_APPROVE')")
    ApiResponse<BatchResponse> approve(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable long id,
                                       HttpServletRequest http) {
        return ApiResponse.ok(BatchResponse.of(payouts.approve(user.actor(), id, context(http)), Map.of()));
    }

    @PostMapping("/batches/{id}/reject")
    @PreAuthorize("hasAuthority('PAYOUT_APPROVE')")
    ApiResponse<BatchResponse> reject(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable long id,
                                      @Valid @RequestBody(required = false) ReasonRequest request,
                                      HttpServletRequest http) {
        return ApiResponse.ok(BatchResponse.of(payouts.reject(user.actor(), id,
                request == null ? null : request.reason(), context(http)), Map.of()));
    }

    @PostMapping("/batches/{id}/cancel")
    @PreAuthorize("hasAuthority('PAYOUT_REQUEST')")
    ApiResponse<BatchResponse> cancel(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable long id,
                                      @Valid @RequestBody(required = false) ReasonRequest request,
                                      HttpServletRequest http) {
        return ApiResponse.ok(BatchResponse.of(payouts.cancel(user.actor(), id,
                request == null ? null : request.reason(), context(http)), Map.of()));
    }

    /** ISO 20022 pain.001.001.09 credit transfer initiation for upload to the paying bank. */
    @PostMapping(value = "/bank-status", consumes = org.springframework.http.MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasAuthority('PAYOUT_APPROVE')")
    ApiResponse<com.payops.payout.application.port.input.BankRailUseCase.ImportResult> uploadBankStatus(
            @AuthenticationPrincipal AuthenticatedUser user,
            @org.springframework.web.bind.annotation.RequestPart("file") org.springframework.web.multipart.MultipartFile file,
            HttpServletRequest http) throws java.io.IOException {
        return ApiResponse.ok(bankRail.applyUploadedReport(user.actor(), file.getOriginalFilename(), file.getBytes(),
                context(http)));
    }

    @GetMapping("/bank-files")
    @PreAuthorize("hasAuthority('PAYMENT_READ')")
    ApiResponse<List<com.payops.payout.application.port.output.BankFileRepository.BankFile>> bankFiles(
            @AuthenticationPrincipal AuthenticatedUser user) {
        return ApiResponse.ok(bankRail.files(user.organizationId()));
    }

    @GetMapping("/batches/{id}/pain001")
    @PreAuthorize(READ)
    ResponseEntity<byte[]> pain001(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable long id,
                                   HttpServletRequest http) {
        PayoutBatchUseCase.ExportData data = payouts.export(user.actor(), id, context(http));
        byte[] body = Pain001Writer.write(data, clock.instant());
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_XML)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename("pain001-" + data.batch().reference() + ".xml").build().toString())
                .header("X-Content-Type-Options", "nosniff")
                .body(body);
    }

    @GetMapping("/settings")
    @PreAuthorize(READ)
    ApiResponse<SettingsResponse> settings(@AuthenticationPrincipal AuthenticatedUser user) {
        return ApiResponse.ok(SettingsResponse.of(payouts.settings(user.organizationId()), payouts.maxBatchItems()));
    }

    @PutMapping("/settings")
    @PreAuthorize("hasAuthority('PAYOUT_APPROVE')")
    ApiResponse<SettingsResponse> updateSettings(@AuthenticationPrincipal AuthenticatedUser user,
                                                 @Valid @RequestBody SettingsRequest request,
                                                 HttpServletRequest http) {
        PayoutSettings saved = payouts.updateSettings(user.actor(), new PayoutBatchUseCase.SettingsCommand(
                request.debtorName(), request.debtorIban(), request.debtorBic(), request.approvalThresholds()),
                context(http));
        return ApiResponse.ok(SettingsResponse.of(saved, payouts.maxBatchItems()));
    }

    /** Four-eyes violations are an authorisation failure, not a validation error. */
    @ExceptionHandler(FourEyesRequiredException.class)
    ResponseEntity<ApiResponse<Void>> fourEyes(FourEyesRequiredException ex) {
        return ResponseEntity.status(HttpStatus.FORBIDDEN).body(ApiResponse.fail(new ApiError(ex.code(),
                ex.getMessage(), null, MDC.get(CorrelationIdFilter.MDC_KEY))));
    }

    /**
     * Row errors as {@code fields}: key {@code <row>:<field>:<code>} (row 0 = the file), value the
     * English message.
     */
    @ExceptionHandler(PayoutValidationException.class)
    ResponseEntity<ApiResponse<Void>> invalidRows(PayoutValidationException ex) {
        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY).body(ApiResponse.fail(new ApiError(ex.code(),
                ex.getMessage(), rowFields(ex.errors()), MDC.get(CorrelationIdFilter.MDC_KEY))));
    }

    static Map<String, String> rowFields(List<RowError> errors) {
        Map<String, String> fields = new LinkedHashMap<>();
        for (RowError e : errors.subList(0, Math.min(errors.size(), 200))) {
            fields.putIfAbsent(e.row() + ":" + (e.field() == null ? "file" : e.field()) + ":" + e.code(),
                    e.message());
        }
        return fields;
    }

    private static String read(MultipartFile file) {
        if (file.isEmpty()) {
            throw new DomainException("CSV_EMPTY", "The uploaded file is empty");
        }
        String name = file.getOriginalFilename() == null ? "" : file.getOriginalFilename().toLowerCase(Locale.ROOT);
        String type = file.getContentType() == null ? "application/octet-stream"
                : file.getContentType().toLowerCase(Locale.ROOT).split(";")[0].trim();
        if (!(name.endsWith(".csv") || name.endsWith(".txt")) || !CSV_TYPES.contains(type)) {
            throw new DomainException("UNSUPPORTED_FILE_TYPE", "Upload a payout CSV file (.csv)");
        }
        if (file.getSize() > 2L * 1024 * 1024) {
            throw new DomainException("CSV_TOO_LARGE", "A payout CSV can be at most 2 MB");
        }
        try {
            return new String(file.getBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new DomainException("CSV_MALFORMED", "The uploaded file could not be read");
        }
    }

    private static RequestContext context(HttpServletRequest request) {
        ClientInfo info = ClientInfo.from(request);
        return new RequestContext(info.ipAddress(), info.userAgent());
    }

    // ------------------------------------------------------------------ DTOs

    /** Either {@code beneficiaryId} or the beneficiary's name and IBAN. Amount as a decimal string or number. */
    record ItemRequest(Long beneficiaryId, @Size(max = 200) String name, @Size(max = 50) String iban,
                       @Size(max = 2) String country, @Size(max = 3) String currency, @Size(max = 40) String amount,
                       @Size(max = 320) String email, @Size(max = 100) String reference) {

        PayoutLine toLine(int row) {
            return new PayoutLine(row, beneficiaryId, name, iban, country, currency, amount, email, reference);
        }
    }

    record CreateBatchRequest(@Size(max = 140) String name, @NotEmpty @Size(max = 10000) List<@Valid ItemRequest> items,
                              Boolean submit) {
    }

    record ReasonRequest(@Size(max = 500) String reason) {
    }

    record SettingsRequest(@Size(max = 140) String debtorName, @Size(max = 50) String debtorIban,
                           @Size(max = 11) String debtorBic, Map<String, BigDecimal> approvalThresholds) {
    }

    record SettingsResponse(String debtorName, String debtorIban, String debtorBic,
                            Map<String, BigDecimal> approvalThresholds, int maxBatchItems) {

        static SettingsResponse of(PayoutSettings s, int maxItems) {
            return new SettingsResponse(s.debtorName(), s.debtorIban(), s.debtorBic(), s.approvalThresholds(),
                    maxItems);
        }
    }

    record BatchResponse(long id, String reference, String name, PayoutSource source, PayoutBatchStatus status,
                         boolean secondApprovalRequired, boolean awaitingSecondApproval, long createdBy,
                         String createdByEmail, Long firstApprovedBy, String firstApprovedByEmail,
                         Instant firstApprovedAt, Long approvedBy, String approvedByEmail, Instant approvedAt,
                         Long decidedBy, String decidedByEmail, String decisionNote, Instant submittedAt,
                         Instant processingStartedAt, Instant completedAt, int itemCount, int succeededCount,
                         int failedCount, Map<String, BigDecimal> totals, Instant createdAt, Instant updatedAt,
                         long version) {

        static BatchResponse of(BatchSummary s) {
            return of(s.batch(), s.totals());
        }

        static BatchResponse of(PayoutBatch b, Map<String, BigDecimal> totals) {
            return new BatchResponse(b.id(), b.reference(), b.name(), b.source(), b.status(),
                    b.secondApprovalRequired(), b.awaitingSecondApproval(), b.createdBy(), b.createdByEmail(),
                    b.firstApprovedBy(), b.firstApprovedByEmail(), b.firstApprovedAt(), b.approvedBy(),
                    b.approvedByEmail(), b.approvedAt(), b.decidedBy(), b.decidedByEmail(), b.decisionNote(),
                    b.submittedAt(), b.processingStartedAt(), b.completedAt(), b.itemCount(), b.succeededCount(),
                    b.failedCount(), totals, b.createdAt(), b.updatedAt(), b.version());
        }
    }

    record ItemResponse(long id, int lineNo, long beneficiaryId, String beneficiaryName, String iban, String country,
                        BigDecimal amount, String currency, String endToEndId, String remittance,
                        PayoutItemStatus status, int attempts, Instant nextAttemptAt, String externalId,
                        String failureCode, String failureReason, Instant completedAt, boolean beneficiaryBlocked) {

        static ItemResponse of(PayoutItem i, Set<Long> blocked) {
            return new ItemResponse(i.id(), i.lineNo(), i.beneficiaryId(), i.beneficiaryName(), i.iban(), i.country(),
                    i.amount(), i.currency(), i.endToEndId(), i.remittance(), i.status(), i.attempts(),
                    i.nextAttemptAt(), i.externalId(), i.failureCode(), i.failureReason(), i.completedAt(),
                    blocked.contains(i.beneficiaryId()));
        }
    }

    record BatchDetailResponse(BatchResponse batch, List<ItemResponse> items, int blockedBeneficiaries) {

        static BatchDetailResponse of(BatchDetail d) {
            return new BatchDetailResponse(BatchResponse.of(d.batch(), d.totals()),
                    d.items().stream().map(i -> ItemResponse.of(i, d.blockedBeneficiaryIds())).toList(),
                    d.blockedBeneficiaryIds().size());
        }
    }

    record PreviewResponse(List<PreviewRow> rows, List<RowError> errors, Map<String, BigDecimal> totals,
                           int maxRows, boolean valid, int validRows) {

        static PreviewResponse of(CsvPreview p) {
            return new PreviewResponse(p.rows(), p.errors(), p.totals(), p.maxRows(), p.valid(),
                    (int) p.rows().stream().filter(PreviewRow::valid).count());
        }
    }
}
