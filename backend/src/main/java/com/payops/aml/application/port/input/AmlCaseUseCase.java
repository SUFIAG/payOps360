package com.payops.aml.application.port.input;

import com.payops.aml.domain.AmlAlert;
import com.payops.aml.domain.AmlCase;
import com.payops.aml.domain.AmlCaseEvent;
import com.payops.aml.domain.AmlCaseStatus;
import com.payops.aml.domain.MonitoredPayment;
import com.payops.shared.application.Actor;
import com.payops.shared.application.RequestContext;
import com.payops.shared.domain.PageQuery;
import com.payops.shared.domain.PageResult;
import com.payops.shared.domain.Severity;

import java.time.Instant;
import java.util.List;

/** AML case management: review queue, investigation workflow and STR filing. */
public interface AmlCaseUseCase {

    PageResult<CaseSummary> search(long organizationId, CaseFilter filter, PageQuery page);

    Kpis kpis(long organizationId);

    /** @throws com.payops.shared.domain.NotFoundException when the case is not in the tenant */
    CaseDetail get(long organizationId, long caseId);

    /**
     * Moves a case (not to REPORTED, see {@link #fileReport}). Audited as AML_CASE_CHANGED.
     *
     * @throws com.payops.aml.domain.AmlFourEyesRequiredException closing an escalated case one escalated oneself
     */
    CaseDetail transition(Actor actor, long caseId, AmlCaseStatus target, String note, Long expectedVersion,
                          RequestContext context);

    /** Records the filed STR (reference number and filing time) and closes the case as REPORTED. AML_REPORT_FILED. */
    CaseDetail fileReport(Actor actor, long caseId, String strReference, Instant filedAt, String note,
                          Long expectedVersion, RequestContext context);

    /**
     * Assigns the case to the user with {@code assigneeEmail} (who must hold AML_REVIEW in the
     * organisation); null or blank unassigns it.
     */
    CaseDetail assign(Actor actor, long caseId, String assigneeEmail, RequestContext context);

    CaseDetail addNote(Actor actor, long caseId, String note, RequestContext context);

    /** goAML-style XML or CSV of the case's transactions, for the STR filing. Audited as EVIDENCE_EXPORTED. */
    StrExport exportStr(Actor actor, long caseId, ExportFormat format, RequestContext context);

    enum ExportFormat { XML, CSV }

    /** Filters; null means any. {@code overdue} keeps active cases past their SLA. */
    record CaseFilter(AmlCaseStatus status, Severity severity, String customerRef, Boolean assignedToMe,
                      Long actorUserId, boolean overdue) {
    }

    record CaseSummary(AmlCase amlCase, int alertCount, List<String> rules, Instant lastAlertAt, boolean overdue) {
    }

    record CaseDetail(AmlCase amlCase, boolean overdue, List<AmlAlert> alerts, List<MonitoredPayment> transactions,
                      List<AmlCaseEvent> events) {
    }

    record Kpis(long open, long investigating, long escalated, long overdue, long reportedLast30Days,
                long closedFalsePositiveLast30Days, long alertsLast7Days) {
    }

    record StrExport(String fileName, String contentType, byte[] content) {
    }
}
