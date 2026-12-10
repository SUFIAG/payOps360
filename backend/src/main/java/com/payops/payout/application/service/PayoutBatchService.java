package com.payops.payout.application.service;

import com.payops.audit.domain.AuditAction;
import com.payops.payout.application.port.input.PayoutBatchUseCase;
import com.payops.payout.application.port.output.BeneficiaryRepository;
import com.payops.payout.application.port.output.PayoutRepository;
import com.payops.payout.application.port.output.PayoutSettingsRepository;
import com.payops.payout.domain.ApprovalPolicy;
import com.payops.payout.domain.Beneficiary;
import com.payops.payout.domain.BeneficiaryScreeningStatus;
import com.payops.payout.domain.Iban;
import com.payops.payout.domain.PayoutBatch;
import com.payops.payout.domain.PayoutBatchStatus;
import com.payops.payout.domain.PayoutCsvParser;
import com.payops.payout.domain.PayoutDetails;
import com.payops.payout.domain.PayoutItem;
import com.payops.payout.domain.PayoutItemStatus;
import com.payops.payout.domain.PayoutLine;
import com.payops.payout.domain.PayoutLineValidator;
import com.payops.payout.domain.PayoutSettings;
import com.payops.payout.domain.PayoutSource;
import com.payops.payout.domain.PayoutTotals;
import com.payops.payout.domain.PayoutValidationException;
import com.payops.payout.domain.RowError;
import com.payops.payout.domain.ValidatedLine;
import com.payops.shared.application.Actor;
import com.payops.shared.application.RequestContext;
import com.payops.shared.domain.ConflictException;
import com.payops.shared.domain.DomainException;
import com.payops.shared.domain.NotFoundException;
import com.payops.shared.domain.PageQuery;
import com.payops.shared.domain.PageResult;
import com.payops.shared.domain.References;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Currency;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;

@Service
@RequiredArgsConstructor
@Transactional
public class PayoutBatchService implements PayoutBatchUseCase {

    private static final Pattern BIC = Pattern.compile("^[A-Z]{6}[A-Z0-9]{2}([A-Z0-9]{3})?$");
    private static final DateTimeFormatter DEFAULT_NAME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
            .withZone(ZoneId.of("Asia/Riyadh"));

    private final PayoutRepository payouts;
    private final BeneficiaryRepository beneficiaries;
    private final BeneficiaryService beneficiaryService;
    private final PayoutSettingsRepository settingsRepository;
    private final PayoutAudit audit;
    private final PayoutLimits limits;
    private final Clock clock;

    // ------------------------------------------------------------------ creation

    @Override
    public PayoutBatch create(Actor actor, CreateCommand command, RequestContext context) {
        List<PayoutLine> lines = command.lines() == null ? List.of() : command.lines();
        if (lines.isEmpty()) {
            throw new DomainException("PAYOUT_EMPTY", "A payout batch needs at least one item");
        }
        if (lines.size() > limits.maxBatchItems()) {
            throw new DomainException("PAYOUT_TOO_MANY_ITEMS", "A payout batch can have at most "
                    + limits.maxBatchItems() + " items; split it into several batches");
        }
        Resolution resolution = resolve(actor.organizationId(), lines);
        if (!resolution.errors.isEmpty()) {
            throw new PayoutValidationException(resolution.errors);
        }

        Instant now = clock.instant();
        String name = batchName(command.name(), now);
        PayoutSource source = command.source() == null ? PayoutSource.API : command.source();
        PayoutBatch batch = payouts.insertBatch(PayoutBatch.draft(actor.organizationId(), References.next("PYB"),
                name, source, actor.userId(), actor.email(), resolution.valid.size(), now));

        List<PayoutItem> items = new ArrayList<>();
        int lineNo = 0;
        for (ValidatedLine line : resolution.valid) {
            Beneficiary beneficiary = resolution.existing.get(line.row());
            if (beneficiary == null) {
                beneficiary = beneficiaryService.findOrCreate(actor, line.details(), context);
            }
            // Pay the screened beneficiary record; amount, currency and reference come from the row.
            PayoutDetails details = new PayoutDetails(beneficiary.name(), beneficiary.iban(), beneficiary.country(),
                    line.details().currency(), beneficiary.email(), line.details().reference());
            lineNo++;
            items.add(PayoutItem.create(actor.organizationId(), batch.id(), lineNo, beneficiary.id(), details,
                    line.amount(), batch.reference() + "-" + lineNo, now));
        }
        payouts.insertItems(items);

        Map<String, BigDecimal> totals = PayoutTotals.perCurrency(items, PayoutItem::currency, PayoutItem::amount);
        Map<String, String> details = new LinkedHashMap<>();
        details.put("reference", batch.reference());
        details.put("source", source.name());
        details.put("items", String.valueOf(items.size()));
        details.put("totals", describe(totals));
        audit.record(actor, AuditAction.PAYOUT_BATCH_CREATED, "PAYOUT_BATCH", String.valueOf(batch.id()), context,
                details);
        return command.submit() ? doSubmit(actor, batch, totals, context) : batch;
    }

    @Override
    @Transactional(readOnly = true)
    public CsvPreview previewCsv(Actor actor, String content) {
        PayoutCsvParser.Parsed parsed = PayoutCsvParser.parse(content, limits.maxBatchItems());
        Resolution resolution = resolve(actor.organizationId(), parsed.lines());
        List<RowError> errors = new ArrayList<>(parsed.errors());
        errors.addAll(resolution.errors);
        errors.sort((a, b) -> Integer.compare(a.row(), b.row()));
        Map<String, BigDecimal> totals = PayoutTotals.perCurrency(resolution.valid, l -> l.details().currency(),
                ValidatedLine::amount);
        return new CsvPreview(resolution.preview, errors, totals, limits.maxBatchItems());
    }

    @Override
    public PayoutBatch createFromCsv(Actor actor, String name, String content, boolean submit,
                                     RequestContext context) {
        PayoutCsvParser.Parsed parsed = PayoutCsvParser.parse(content, limits.maxBatchItems());
        if (!parsed.errors().isEmpty()) {
            List<RowError> all = new ArrayList<>(parsed.errors());
            all.addAll(resolve(actor.organizationId(), parsed.lines()).errors);
            throw new PayoutValidationException(all);
        }
        return create(actor, new CreateCommand(name, parsed.lines(), submit, PayoutSource.CSV), context);
    }

    @Override
    public PayoutBatch createSingle(Actor actor, PayoutLine line, RequestContext context) {
        String name = line.reference() == null || line.reference().isBlank() ? null : line.reference().trim();
        return create(actor, new CreateCommand(name == null ? null : "Single payout: " + name, List.of(line), true,
                PayoutSource.SINGLE), context);
    }

    // ------------------------------------------------------------------ decisions

    @Override
    public PayoutBatch submit(Actor actor, long batchId, RequestContext context) {
        PayoutBatch batch = load(actor.organizationId(), batchId);
        List<PayoutItem> items = payouts.items(actor.organizationId(), batchId);
        return doSubmit(actor, batch, PayoutTotals.perCurrency(items, PayoutItem::currency, PayoutItem::amount),
                context);
    }

    private PayoutBatch doSubmit(Actor actor, PayoutBatch batch, Map<String, BigDecimal> totals,
                                 RequestContext context) {
        PayoutSettings settings = settings(batch.organizationId());
        boolean second = ApprovalPolicy.requiresSecondApproval(totals, settings.approvalThresholds());
        PayoutBatch submitted = payouts.updateBatch(batch.submit(second, clock.instant()));
        audit.record(actor, AuditAction.PAYOUT_BATCH_CREATED, "PAYOUT_BATCH", String.valueOf(submitted.id()),
                context, Map.of("reference", submitted.reference(), "status", submitted.status().name(),
                        "secondApprovalRequired", String.valueOf(second)));
        return submitted;
    }

    @Override
    public PayoutBatch approve(Actor actor, long batchId, RequestContext context) {
        long org = actor.organizationId();
        PayoutBatch batch = load(org, batchId);
        if (batch.status() == PayoutBatchStatus.PENDING_APPROVAL) {
            Set<Long> blocked = payouts.blockedBeneficiaries(org, batchId);
            if (!blocked.isEmpty()) {
                throw new ConflictException("BENEFICIARY_SCREENING_UNRESOLVED", blocked.size()
                        + " beneficiary(ies) of this batch have an unresolved or confirmed sanctions match");
            }
        }
        PayoutBatch approved = payouts.updateBatch(batch.approve(actor.userId(), actor.email(), clock.instant()));
        audit.record(actor, AuditAction.PAYOUT_BATCH_APPROVED, "PAYOUT_BATCH", String.valueOf(batchId), context,
                Map.of("reference", approved.reference(),
                        "stage", approved.awaitingSecondApproval() ? "FIRST_OF_TWO" : "FINAL",
                        "status", approved.status().name()));
        return approved;
    }

    @Override
    public PayoutBatch reject(Actor actor, long batchId, String reason, RequestContext context) {
        PayoutBatch rejected = payouts.updateBatch(load(actor.organizationId(), batchId)
                .reject(actor.userId(), actor.email(), trim(reason), clock.instant()));
        payouts.cancelOpenItems(actor.organizationId(), batchId, clock.instant());
        audit.record(actor, AuditAction.PAYOUT_BATCH_REJECTED, "PAYOUT_BATCH", String.valueOf(batchId), context,
                decisionDetails(rejected));
        return rejected;
    }

    @Override
    public PayoutBatch cancel(Actor actor, long batchId, String reason, RequestContext context) {
        PayoutBatch cancelled = payouts.updateBatch(load(actor.organizationId(), batchId)
                .cancel(actor.userId(), actor.email(), trim(reason), clock.instant()));
        payouts.cancelOpenItems(actor.organizationId(), batchId, clock.instant());
        audit.record(actor, AuditAction.PAYOUT_BATCH_REJECTED, "PAYOUT_BATCH", String.valueOf(batchId), context,
                decisionDetails(cancelled));
        return cancelled;
    }

    // ------------------------------------------------------------------ queries

    @Override
    @Transactional(readOnly = true)
    public PageResult<BatchSummary> search(long organizationId, PayoutBatchStatus status, PageQuery page) {
        PageResult<PayoutBatch> batches = payouts.search(organizationId, status, page);
        Map<Long, Map<String, BigDecimal>> totals = payouts.totals(organizationId,
                batches.items().stream().map(PayoutBatch::id).toList());
        return batches.map(b -> new BatchSummary(b, totals.getOrDefault(b.id(), Map.of())));
    }

    @Override
    @Transactional(readOnly = true)
    public BatchDetail get(long organizationId, long batchId) {
        PayoutBatch batch = load(organizationId, batchId);
        List<PayoutItem> items = payouts.items(organizationId, batchId);
        Map<String, BigDecimal> totals = PayoutTotals.perCurrency(items, PayoutItem::currency, PayoutItem::amount);
        Set<Long> blocked = batch.status().isTerminal() ? Set.of()
                : payouts.blockedBeneficiaries(organizationId, batchId);
        return new BatchDetail(batch, totals, items, blocked);
    }

    @Override
    @Transactional(readOnly = true)
    public Kpis kpis(long organizationId) {
        Map<PayoutBatchStatus, Long> counts = payouts.countByStatus(organizationId);
        Instant since = clock.instant().minus(Duration.ofDays(30));
        return new Kpis(counts, counts.getOrDefault(PayoutBatchStatus.PENDING_APPROVAL, 0L),
                counts.getOrDefault(PayoutBatchStatus.APPROVED, 0L)
                        + counts.getOrDefault(PayoutBatchStatus.PROCESSING, 0L),
                payouts.paidSince(organizationId, since), payouts.failedItemsSince(organizationId, since),
                beneficiaries.countPendingReview(organizationId));
    }

    @Override
    @Transactional(readOnly = true)
    public ExportData export(Actor actor, long batchId, RequestContext context) {
        PayoutBatch batch = load(actor.organizationId(), batchId);
        if (batch.status() == PayoutBatchStatus.REJECTED || batch.status() == PayoutBatchStatus.CANCELLED) {
            throw new ConflictException("PAYOUT_BATCH_NOT_EXPORTABLE",
                    "A " + batch.status() + " batch cannot be exported");
        }
        List<PayoutItem> items = payouts.items(actor.organizationId(), batchId).stream()
                .filter(i -> i.status() != PayoutItemStatus.CANCELLED).toList();
        PayoutSettings settings = settings(actor.organizationId());
        audit.record(actor, AuditAction.ISO20022_EXPORTED, "PAYOUT_BATCH", String.valueOf(batchId), context,
                Map.of("message", "pain.001.001.09", "reference", batch.reference(),
                        "items", String.valueOf(items.size())));
        String party = settings.debtorName() == null ? "PayOps360" : settings.debtorName();
        return new ExportData(batch, items, settings, party);
    }

    // ------------------------------------------------------------------ settings

    @Override
    @Transactional(readOnly = true)
    public PayoutSettings settings(long organizationId) {
        return settingsRepository.find(organizationId).orElse(PayoutSettings.defaults(organizationId));
    }

    @Override
    public PayoutSettings updateSettings(Actor actor, SettingsCommand command, RequestContext context) {
        String debtorIban = trim(command.debtorIban());
        if (debtorIban != null) {
            debtorIban = Iban.parse(debtorIban).value();
        }
        String bic = trim(command.debtorBic());
        if (bic != null) {
            bic = bic.toUpperCase(Locale.ROOT);
            if (!BIC.matcher(bic).matches()) {
                throw new DomainException("BIC_INVALID", "The BIC must have 8 or 11 characters, e.g. RJHISARI");
            }
        }
        Map<String, BigDecimal> thresholds = new TreeMap<>();
        if (command.approvalThresholds() != null) {
            for (Map.Entry<String, BigDecimal> e : command.approvalThresholds().entrySet()) {
                String code = e.getKey() == null ? "" : e.getKey().trim().toUpperCase(Locale.ROOT);
                try {
                    Currency.getInstance(code);
                } catch (IllegalArgumentException ex) {
                    throw new DomainException("CURRENCY_INVALID", "Unknown currency " + code);
                }
                if (e.getValue() == null || e.getValue().signum() <= 0) {
                    throw new DomainException("THRESHOLD_INVALID", "Approval thresholds must be greater than zero");
                }
                thresholds.put(code, e.getValue());
            }
        }
        String debtorName = trim(command.debtorName());
        if (debtorName != null && debtorName.length() > 140) {
            throw new DomainException("NAME_TOO_LONG", "The debtor name is longer than 140 characters");
        }
        PayoutSettings saved = settingsRepository.save(new PayoutSettings(actor.organizationId(), debtorName,
                debtorIban, bic, thresholds));
        Map<String, String> details = new LinkedHashMap<>();
        details.put("area", "payouts");
        details.put("approvalThresholds", describe(thresholds));
        details.put("debtorAccount", debtorIban == null ? "none" : "…" + debtorIban.substring(debtorIban.length() - 4));
        audit.record(actor, AuditAction.ORGANIZATION_SETTINGS_UPDATED, "PAYOUT_SETTINGS",
                String.valueOf(actor.organizationId()), context, details);
        return saved;
    }

    @Override
    public int maxBatchItems() {
        return limits.maxBatchItems();
    }

    // ------------------------------------------------------------------ helpers

    /** Resolves beneficiary ids and validates every row without writing anything. */
    private Resolution resolve(long org, List<PayoutLine> lines) {
        Resolution r = new Resolution();
        Map<String, Optional<Beneficiary>> byIban = new HashMap<>();
        for (PayoutLine raw : lines) {
            PayoutLine line = raw;
            Beneficiary existing = null;
            if (raw.beneficiaryId() != null) {
                Optional<Beneficiary> found = beneficiaries.findById(org, raw.beneficiaryId()).filter(Beneficiary::active);
                if (found.isEmpty()) {
                    r.errors.add(new RowError(raw.row(), "beneficiaryId", "BENEFICIARY_NOT_FOUND",
                            "Beneficiary " + raw.beneficiaryId() + " does not exist or is archived"));
                    r.preview.add(new PreviewRow(raw.row(), raw.name(), raw.iban(), null, raw.country(),
                            raw.currency(), null, raw.reference(), false));
                    continue;
                }
                existing = found.get();
                line = raw.withBeneficiary(existing);
            }
            PayoutLineValidator.Result result = PayoutLineValidator.validate(line);
            if (!result.valid()) {
                r.errors.addAll(result.errors());
                r.preview.add(new PreviewRow(raw.row(), trim(line.name()), trim(line.iban()), null, trim(line.country()),
                        trim(line.currency()), null, trim(line.reference()), false));
                continue;
            }
            ValidatedLine valid = result.line();
            if (existing == null) {
                existing = byIban.computeIfAbsent(valid.details().iban(),
                        iban -> beneficiaries.findActiveByIban(org, iban)).orElse(null);
            }
            if (existing != null && existing.screeningStatus() == BeneficiaryScreeningStatus.BLOCKED) {
                r.errors.add(new RowError(raw.row(), "iban", "BENEFICIARY_BLOCKED",
                        "This beneficiary is blocked after a confirmed sanctions match"));
                r.preview.add(new PreviewRow(raw.row(), valid.details().name(), valid.details().iban(),
                        valid.bankName(), valid.details().country(), valid.details().currency(), valid.amount(),
                        valid.details().reference(), false));
                continue;
            }
            if (existing != null) {
                r.existing.put(valid.row(), existing);
            }
            r.valid.add(valid);
            r.preview.add(new PreviewRow(raw.row(), valid.details().name(), valid.details().iban(), valid.bankName(),
                    valid.details().country(), valid.details().currency(), valid.amount(),
                    valid.details().reference(), true));
        }
        return r;
    }

    private static final class Resolution {
        final List<ValidatedLine> valid = new ArrayList<>();
        final Map<Integer, Beneficiary> existing = new HashMap<>();
        final List<RowError> errors = new ArrayList<>();
        final List<PreviewRow> preview = new ArrayList<>();
    }

    private PayoutBatch load(long org, long id) {
        return payouts.findBatch(org, id).orElseThrow(() -> new NotFoundException("Payout batch", id));
    }

    private static String batchName(String requested, Instant now) {
        String name = trim(requested);
        if (name == null) {
            return "Payout batch " + DEFAULT_NAME.format(now);
        }
        return name.length() > 140 ? name.substring(0, 140) : name;
    }

    private static Map<String, String> decisionDetails(PayoutBatch batch) {
        Map<String, String> details = new LinkedHashMap<>();
        details.put("reference", batch.reference());
        details.put("status", batch.status().name());
        if (batch.decisionNote() != null) {
            details.put("reason", batch.decisionNote());
        }
        return details;
    }

    static String describe(Map<String, BigDecimal> totals) {
        if (totals.isEmpty()) {
            return "none";
        }
        StringBuilder out = new StringBuilder();
        totals.forEach((currency, amount) -> {
            if (!out.isEmpty()) {
                out.append(", ");
            }
            out.append(currency).append(' ').append(amount.toPlainString());
        });
        return out.toString();
    }

    static String trim(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.length() > 500 ? trimmed.substring(0, 500) : trimmed;
    }
}
