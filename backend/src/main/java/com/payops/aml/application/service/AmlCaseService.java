package com.payops.aml.application.service;

import com.payops.aml.application.port.input.AmlCaseUseCase;
import com.payops.aml.application.port.output.AmlCaseRepository;
import com.payops.aml.application.port.output.AmlPaymentSource;
import com.payops.aml.application.port.output.ReviewerDirectory;
import com.payops.aml.domain.AmlAlert;
import com.payops.aml.domain.AmlCase;
import com.payops.aml.domain.AmlCaseEvent;
import com.payops.aml.domain.AmlCaseStatus;
import com.payops.aml.domain.MonitoredPayment;
import com.payops.audit.application.port.input.AuditTrail;
import com.payops.audit.domain.AuditAction;
import com.payops.audit.domain.AuditEntry;
import com.payops.audit.domain.AuditOutcome;
import com.payops.shared.application.Actor;
import com.payops.shared.application.RequestContext;
import com.payops.shared.domain.ConflictException;
import com.payops.shared.domain.DomainException;
import com.payops.shared.domain.NotFoundException;
import com.payops.shared.domain.PageQuery;
import com.payops.shared.domain.PageResult;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class AmlCaseService implements AmlCaseUseCase {

    private final AmlCaseRepository cases;
    private final AmlPaymentSource payments;
    private final ReviewerDirectory reviewers;
    private final AuditTrail auditTrail;
    private final com.payops.aml.application.port.output.GoAmlRepository goAml;
    private final com.payops.aml.application.port.output.StrSubjectDirectory subjects;
    private final TransactionTemplate transactions;
    private final Clock clock;

    @Override
    public PageResult<CaseSummary> search(long organizationId, CaseFilter filter, PageQuery page) {
        return cases.search(organizationId, filter, page, clock.instant());
    }

    @Override
    public Kpis kpis(long organizationId) {
        return cases.kpis(organizationId, clock.instant());
    }

    @Override
    public CaseDetail get(long organizationId, long caseId) {
        AmlCase amlCase = load(organizationId, caseId);
        List<AmlAlert> alerts = cases.alerts(organizationId, caseId);
        Set<String> references = new LinkedHashSet<>();
        for (AmlAlert alert : alerts) {
            references.add(alert.paymentReference());
            references.addAll(alert.relatedReferences());
        }
        List<MonitoredPayment> transactions = references.isEmpty() ? List.of()
                : payments.byReferences(organizationId, references).stream()
                .sorted(Comparator.comparing(MonitoredPayment::createdAt).thenComparing(MonitoredPayment::id))
                .toList();
        return new CaseDetail(amlCase, amlCase.overdue(clock.instant()), alerts, transactions,
                cases.events(organizationId, caseId));
    }

    @Override
    public CaseDetail transition(Actor actor, long caseId, AmlCaseStatus target, String note, Long expectedVersion,
                                 RequestContext context) {
        if (target == null) {
            throw new DomainException("AML_ILLEGAL_TRANSITION", "A target status is required");
        }
        String text = note(note, false);
        transactions.executeWithoutResult(tx -> {
            AmlCase current = loadFresh(actor.organizationId(), caseId, expectedVersion);
            Instant now = clock.instant();
            AmlCase updated = cases.update(current.moveTo(target, actor.userId(), actor.email(), text, now));
            event(actor, updated, AmlCaseEvent.Type.STATUS_CHANGED, current.status(), updated.status(), text, now);
            audit(actor, AuditAction.AML_CASE_CHANGED, updated, context, Map.of("change", "STATUS",
                    "from", current.status().name(), "to", updated.status().name()), now);
        });
        return get(actor.organizationId(), caseId);
    }

    @Override
    public CaseDetail fileReport(Actor actor, long caseId, String strReference, Instant filedAt, String note,
                                 Long expectedVersion, RequestContext context) {
        String text = note(note, false);
        transactions.executeWithoutResult(tx -> {
            AmlCase current = loadFresh(actor.organizationId(), caseId, expectedVersion);
            Instant now = clock.instant();
            AmlCase updated = cases.update(current.fileReport(strReference, filedAt, actor.userId(), actor.email(),
                    now));
            String summary = "STR " + updated.strReference() + " filed at " + updated.strFiledAt()
                    + (text == null ? "" : ". " + text);
            event(actor, updated, AmlCaseEvent.Type.STR_FILED, current.status(), updated.status(),
                    summary.length() > AmlCase.MAX_NOTE ? summary.substring(0, AmlCase.MAX_NOTE) : summary, now);
            audit(actor, AuditAction.AML_REPORT_FILED, updated, context, Map.of("strReference",
                    updated.strReference(), "filedAt", updated.strFiledAt().toString(), "from",
                    current.status().name()), now);
        });
        return get(actor.organizationId(), caseId);
    }

    @Override
    public CaseDetail assign(Actor actor, long caseId, String assigneeEmail, RequestContext context) {
        ReviewerDirectory.Reviewer reviewer = null;
        if (assigneeEmail != null && !assigneeEmail.isBlank()) {
            reviewer = reviewers.find(actor.organizationId(), assigneeEmail.trim())
                    .orElseThrow(() -> new DomainException("AML_ASSIGNEE_INVALID",
                            "The assignee must be an active user of the organisation with the AML review permission"));
        }
        ReviewerDirectory.Reviewer target = reviewer;
        transactions.executeWithoutResult(tx -> {
            AmlCase current = load(actor.organizationId(), caseId);
            Instant now = clock.instant();
            AmlCase updated = cases.update(target == null ? current.assign(null, null, now)
                    : current.assign(target.userId(), target.email(), now));
            String who = target == null ? "unassigned" : target.email();
            event(actor, updated, AmlCaseEvent.Type.ASSIGNED, null, null,
                    target == null ? "Unassigned" : "Assigned to " + who, now);
            audit(actor, AuditAction.AML_CASE_CHANGED, updated, context, Map.of("change", "ASSIGNED",
                    "assignee", who), now);
        });
        return get(actor.organizationId(), caseId);
    }

    @Override
    public CaseDetail addNote(Actor actor, long caseId, String note, RequestContext context) {
        String text = note(note, true);
        transactions.executeWithoutResult(tx -> {
            AmlCase current = load(actor.organizationId(), caseId);
            Instant now = clock.instant();
            event(actor, current, AmlCaseEvent.Type.NOTE, null, null, text, now);
            audit(actor, AuditAction.AML_CASE_CHANGED, current, context, Map.of("change", "NOTE",
                    "length", String.valueOf(text.length())), now);
        });
        return get(actor.organizationId(), caseId);
    }

    @Override
    public StrExport exportStr(Actor actor, long caseId, ExportFormat format, RequestContext context) {
        CaseDetail detail = get(actor.organizationId(), caseId);
        Instant now = clock.instant();
        ExportFormat f = format == null ? ExportFormat.XML : format;
        String base = "str-" + detail.amlCase().reference();
        StrExport export = f == ExportFormat.CSV
                ? new StrExport(base + ".csv", "text/csv", StrDocument.csv(detail))
                : new StrExport(base + ".xml", "application/xml", StrDocument.goAmlXml(detail, now,
                        goAml.settings(actor.organizationId()).orElse(
                                com.payops.aml.domain.GoAmlSettings.empty(actor.organizationId())),
                        subjects.find(actor.organizationId(), detail.amlCase().customerRef()).orElse(null)));
        Map<String, String> details = new LinkedHashMap<>();
        details.put("format", f.name());
        details.put("transactions", String.valueOf(detail.transactions().size()));
        audit(actor, AuditAction.EVIDENCE_EXPORTED, detail.amlCase(), context, details, now);
        return export;
    }

    // ---------------------------------------------------------------------- helpers

    private AmlCase load(long organizationId, long caseId) {
        return cases.findById(organizationId, caseId).orElseThrow(() -> new NotFoundException("AML case", caseId));
    }

    private AmlCase loadFresh(long organizationId, long caseId, Long expectedVersion) {
        AmlCase current = load(organizationId, caseId);
        if (expectedVersion != null && expectedVersion != current.version()) {
            throw new ConflictException("AML_CASE_STALE", "Case " + current.reference()
                    + " was changed by someone else. Reload and try again.");
        }
        return current;
    }

    private static String note(String note, boolean required) {
        String text = note == null || note.isBlank() ? null : note.trim();
        if (required && text == null) {
            throw new DomainException("AML_NOTE_REQUIRED", "A note is required");
        }
        if (text != null && text.length() > AmlCase.MAX_NOTE) {
            throw new DomainException("AML_NOTE_TOO_LONG", "A note is at most " + AmlCase.MAX_NOTE + " characters");
        }
        return text;
    }

    private void event(Actor actor, AmlCase amlCase, AmlCaseEvent.Type type, AmlCaseStatus from, AmlCaseStatus to,
                       String note, Instant now) {
        cases.insertEvent(new AmlCaseEvent(null, actor.organizationId(), amlCase.id(), type, from, to, note,
                actor.userId(), actor.email(), now));
    }

    private void audit(Actor actor, AuditAction action, AmlCase amlCase, RequestContext context,
                       Map<String, String> details, Instant now) {
        Map<String, String> all = new LinkedHashMap<>(details);
        all.put("customerRef", amlCase.customerRef());
        auditTrail.record(new AuditEntry(actor.organizationId(), actor.userId(), actor.email(), action, "AML_CASE",
                amlCase.reference(), AuditOutcome.SUCCESS, context.ipAddress(), context.userAgent(), all, now));
    }
}
