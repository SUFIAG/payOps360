package com.payops.aml.application.service;

import com.payops.aml.application.port.input.AmlCaseUseCase;
import com.payops.aml.application.port.input.AmlCaseUseCase.CaseDetail;
import com.payops.aml.application.port.input.GoAmlUseCase;
import com.payops.aml.application.port.output.AmlCaseRepository;
import com.payops.aml.application.port.output.GoAmlGateway;
import com.payops.aml.application.port.output.GoAmlRepository;
import com.payops.aml.application.port.output.GoAmlRepository.Submission;
import com.payops.aml.application.port.output.StrSubjectDirectory;
import com.payops.aml.domain.AmlCaseEvent;
import com.payops.aml.domain.AmlCaseStatus;
import com.payops.aml.domain.GoAmlSettings;
import com.payops.aml.domain.StrSubject;
import com.payops.audit.application.port.input.AuditTrail;
import com.payops.audit.domain.AuditAction;
import com.payops.audit.domain.AuditEntry;
import com.payops.audit.domain.AuditOutcome;
import com.payops.shared.application.Actor;
import com.payops.shared.application.RequestContext;
import com.payops.shared.domain.DomainException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * goAML profile and electronic STR submission. Submission is a deliberate MLRO action: the report
 * must be complete (no gaps), the case must be escalated, and a successful submission is recorded
 * as a case event and in the audit trail. Closing the case as REPORTED stays a separate step
 * ({@link AmlCaseUseCase#fileReport}) with the FIU reference.
 */
@Service
@RequiredArgsConstructor
@Transactional
public class GoAmlService implements GoAmlUseCase {

    private static final Pattern CODE = Pattern.compile("^[A-Za-z0-9_.-]{1,50}$");
    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]{1,64}@[^@\\s]{1,255}\\.[^@\\s]{2,}$");

    private final GoAmlRepository repository;
    private final StrSubjectDirectory subjects;
    private final GoAmlGateway gateway;
    private final AmlCaseUseCase cases;
    private final AmlCaseRepository caseRepository;
    private final AuditTrail auditTrail;
    private final Clock clock;

    @Override
    @Transactional(readOnly = true)
    public SettingsView settings(long organizationId) {
        GoAmlSettings s = load(organizationId);
        return new SettingsView(s, gateway.configured(), s.profileGaps());
    }

    @Override
    public SettingsView update(Actor actor, SettingsCommand c, RequestContext context) {
        String currency = c.currencyCodeLocal() == null || c.currencyCodeLocal().isBlank() ? "SAR"
                : c.currencyCodeLocal().trim().toUpperCase(Locale.ROOT);
        if (!currency.matches("^[A-Z]{3}$")) {
            throw invalid("Local currency must be a 3-letter ISO code");
        }
        if (c.reportingEmail() != null && !c.reportingEmail().isBlank() && !EMAIL.matcher(c.reportingEmail().trim()).matches()) {
            throw invalid("Enter a valid reporting e-mail address");
        }
        GoAmlSettings.SubmissionMode mode = c.submissionMode() == null ? GoAmlSettings.SubmissionMode.MANUAL
                : c.submissionMode();
        if (mode == GoAmlSettings.SubmissionMode.HTTPS && !gateway.configured()) {
            throw invalid("Electronic submission is not enabled on this platform; use MANUAL");
        }
        Instant now = clock.instant();
        boolean credentialStored = c.credential() != null ? !c.credential().isBlank() : load(actor.organizationId()).credentialStored();
        GoAmlSettings s = new GoAmlSettings(actor.organizationId(), text(c.rentityId(), 50), text(c.rentityBranch(), 255),
                text(c.reportingFirstName(), 100), text(c.reportingLastName(), 100), text(c.reportingEmail(), 255),
                text(c.reportingOccupation(), 255), currency, code(c.fundsCode()), codes(c.transmodeCodes()),
                codes(c.indicatorCodes()), mode, credentialStored, now, actor.email());
        repository.saveSettings(s, c.credential());
        Map<String, String> details = new LinkedHashMap<>();
        details.put("change", "goaml-settings");
        details.put("mode", mode.name());
        details.put("credentialChanged", String.valueOf(c.credential() != null));
        audit(actor, AuditAction.AML_CASE_CHANGED, "AML_GOAML_SETTINGS", String.valueOf(actor.organizationId()),
                context, details, now);
        return new SettingsView(s, gateway.configured(), s.profileGaps());
    }

    @Override
    @Transactional(readOnly = true)
    public Readiness readiness(long organizationId, long caseId) {
        CaseDetail detail = cases.get(organizationId, caseId);
        return readiness(load(organizationId), detail, subject(organizationId, detail));
    }

    @Override
    public SubmissionView submit(Actor actor, long caseId, RequestContext context) {
        GoAmlSettings s = load(actor.organizationId());
        if (s.submissionMode() != GoAmlSettings.SubmissionMode.HTTPS || !gateway.configured()) {
            throw new DomainException("GOAML_MANUAL_MODE", "Electronic submission is off. Download the XML and "
                    + "upload it on the FIU portal, then record the filing.");
        }
        CaseDetail detail = cases.get(actor.organizationId(), caseId);
        if (detail.amlCase().status() != AmlCaseStatus.ESCALATED) {
            throw new DomainException("GOAML_NOT_ESCALATED", "Only an escalated case can be reported");
        }
        StrSubject subject = subject(actor.organizationId(), detail);
        Readiness ready = readiness(s, detail, subject);
        if (!ready.ready()) {
            throw new DomainException("GOAML_NOT_READY", "The report is incomplete: " + String.join(", ", ready.gaps()));
        }
        String credential = repository.credential(actor.organizationId())
                .orElseThrow(() -> new DomainException("GOAML_NOT_READY", "No FIU credential is stored"));
        Instant now = clock.instant();
        byte[] xml = StrDocument.goAmlXml(detail, now, s, subject);
        GoAmlGateway.Result result;
        try {
            result = gateway.submit(credential, xml, detail.amlCase().reference());
        } catch (RuntimeException e) {
            result = new GoAmlGateway.Result(false, null, null, e.getClass().getSimpleName() + ": " + e.getMessage());
        }
        String excerpt = result.responseExcerpt() == null ? null
                : result.responseExcerpt().substring(0, Math.min(1000, result.responseExcerpt().length()));
        repository.recordSubmission(new Submission(actor.organizationId(), caseId, s.submissionMode().name(),
                result.success(), result.httpStatus(), result.fiuReference(), excerpt, sha256(xml), actor.userId(),
                actor.email(), now));
        caseRepository.insertEvent(new AmlCaseEvent(null, actor.organizationId(), caseId,
                AmlCaseEvent.Type.STR_SUBMITTED, null, null, (result.success() ? "Submitted to the FIU" : "Submission failed")
                + (result.fiuReference() == null ? "" : ", FIU reference " + result.fiuReference()),
                actor.userId(), actor.email(), now));
        Map<String, String> details = new LinkedHashMap<>();
        details.put("success", String.valueOf(result.success()));
        details.put("httpStatus", String.valueOf(result.httpStatus()));
        if (result.fiuReference() != null) {
            details.put("fiuReference", result.fiuReference());
        }
        audit(actor, AuditAction.AML_REPORT_FILED, "AML_CASE", detail.amlCase().reference(), context, details, now);
        return new SubmissionView(result.success(), result.httpStatus(), result.fiuReference(),
                result.success() ? "Submitted" : excerpt);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Submission> submissions(long organizationId, long caseId) {
        cases.get(organizationId, caseId);
        return repository.submissions(organizationId, caseId);
    }

    static Readiness readiness(GoAmlSettings s, CaseDetail detail, StrSubject subject) {
        List<String> gaps = new ArrayList<>(s.profileGaps());
        List<String> withoutKyc = new ArrayList<>();
        if (subject == null) {
            gaps.add("SUBJECT_KYC");
            withoutKyc.add(detail.amlCase().customerRef());
        } else if (subject.fullName() == null || subject.fullName().isBlank()) {
            gaps.add("SUBJECT_NAME");
        }
        if (detail.transactions().isEmpty()) {
            gaps.add("NO_TRANSACTIONS");
        }
        if (detail.alerts().isEmpty()) {
            gaps.add("NO_INDICATORS");
        }
        return new Readiness(gaps.isEmpty(), gaps, withoutKyc);
    }

    private StrSubject subject(long organizationId, CaseDetail detail) {
        return subjects.find(organizationId, detail.amlCase().customerRef()).orElse(null);
    }

    private GoAmlSettings load(long organizationId) {
        return repository.settings(organizationId).orElse(GoAmlSettings.empty(organizationId));
    }

    private static String text(String value, int max) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String v = value.trim();
        if (v.length() > max) {
            throw invalid("A value is longer than " + max + " characters");
        }
        return v;
    }

    private static String code(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        if (!CODE.matcher(value.trim()).matches()) {
            throw invalid("Codes use letters, digits, '.', '_' or '-' only (at most 50)");
        }
        return value.trim();
    }

    private static Map<String, String> codes(Map<String, String> values) {
        Map<String, String> result = new LinkedHashMap<>();
        if (values == null) {
            return result;
        }
        if (values.size() > 50) {
            throw invalid("At most 50 code mappings");
        }
        values.forEach((k, v) -> {
            String key = code(k);
            String val = code(v);
            if (key != null && val != null) {
                result.put(key, val);
            }
        });
        return result;
    }

    private static DomainException invalid(String message) {
        return new DomainException("GOAML_SETTINGS_INVALID", message);
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private void audit(Actor actor, AuditAction action, String type, String id, RequestContext context,
                       Map<String, String> details, Instant now) {
        auditTrail.record(new AuditEntry(actor.organizationId(), actor.userId(), actor.email(), action, type, id,
                AuditOutcome.SUCCESS, context.ipAddress(), context.userAgent(), details, now));
    }

}
