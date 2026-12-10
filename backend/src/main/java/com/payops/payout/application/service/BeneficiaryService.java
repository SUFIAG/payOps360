package com.payops.payout.application.service;

import com.payops.audit.domain.AuditAction;
import com.payops.payout.application.port.input.BeneficiaryUseCase;
import com.payops.payout.application.port.output.BeneficiaryRepository;
import com.payops.payout.application.port.output.BeneficiaryScreening;
import com.payops.payout.domain.Beneficiary;
import com.payops.payout.domain.BeneficiaryScreeningStatus;
import com.payops.payout.domain.Iban;
import com.payops.payout.domain.PayoutDetails;
import com.payops.payout.domain.PayoutLine;
import com.payops.payout.domain.PayoutLineValidator;
import com.payops.payout.domain.PayoutValidationException;
import com.payops.payout.domain.SaudiBanks;
import com.payops.shared.application.Actor;
import com.payops.shared.application.RequestContext;
import com.payops.shared.domain.ConflictException;
import com.payops.shared.domain.NotFoundException;
import com.payops.shared.domain.PageQuery;
import com.payops.shared.domain.PageResult;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

@Service
@RequiredArgsConstructor
@Transactional
public class BeneficiaryService implements BeneficiaryUseCase {

    private final BeneficiaryRepository beneficiaries;
    private final BeneficiaryScreening screening;
    private final PayoutAudit audit;
    private final Clock clock;

    @Override
    @Transactional(readOnly = true)
    public PageResult<Beneficiary> search(long organizationId, String query, BeneficiaryScreeningStatus status,
                                          boolean includeArchived, PageQuery page) {
        String q = query == null || query.isBlank() ? null : query.trim();
        return beneficiaries.search(organizationId, q, status, includeArchived, page);
    }

    @Override
    @Transactional(readOnly = true)
    public Beneficiary get(long organizationId, long id) {
        return load(organizationId, id);
    }

    @Override
    public Beneficiary create(Actor actor, BeneficiaryCommand command, RequestContext context) {
        PayoutDetails details = validate(command);
        if (beneficiaries.findActiveByIban(actor.organizationId(), details.iban()).isPresent()) {
            throw new ConflictException("BENEFICIARY_EXISTS", "A beneficiary with this IBAN already exists");
        }
        return createScreened(actor, details, context);
    }

    /**
     * The active beneficiary with this IBAN, or a new, screened one. Used for inline payout rows.
     * Runs in the caller's transaction.
     */
    Beneficiary findOrCreate(Actor actor, PayoutDetails details, RequestContext context) {
        Optional<Beneficiary> existing = beneficiaries.findActiveByIban(actor.organizationId(), details.iban());
        return existing.orElseGet(() -> createScreened(actor, details, context));
    }

    private Beneficiary createScreened(Actor actor, PayoutDetails details, RequestContext context) {
        BeneficiaryScreening.Outcome outcome = screening.screen(details.name(), details.country());
        Beneficiary created = beneficiaries.insert(Beneficiary.create(actor.organizationId(), details,
                actor.isSystem() ? null : actor.userId(), clock.instant())
                .screened(outcome.status(), outcome.detail(), clock.instant()));
        audit(actor, created, "CREATED", context);
        return created;
    }

    @Override
    public Beneficiary update(Actor actor, long id, BeneficiaryCommand command, RequestContext context) {
        Beneficiary current = load(actor.organizationId(), id);
        PayoutDetails details = validate(command);
        Beneficiary edited = current.edit(details, clock.instant());
        if (current.needsRescreen(details)) {
            BeneficiaryScreening.Outcome outcome = screening.screen(details.name(), details.country());
            edited = edited.screened(outcome.status(), outcome.detail(), clock.instant());
        }
        Beneficiary saved = beneficiaries.update(edited);
        audit(actor, saved, "UPDATED", context);
        return saved;
    }

    @Override
    public Beneficiary archive(Actor actor, long id, RequestContext context) {
        Beneficiary saved = beneficiaries.update(load(actor.organizationId(), id).archive(clock.instant()));
        audit(actor, saved, "ARCHIVED", context);
        return saved;
    }

    @Override
    public Beneficiary rescreen(Actor actor, long id, RequestContext context) {
        Beneficiary current = load(actor.organizationId(), id);
        if (current.screeningStatus() == BeneficiaryScreeningStatus.BLOCKED) {
            throw new ConflictException("BENEFICIARY_BLOCKED", "A blocked beneficiary stays blocked");
        }
        BeneficiaryScreening.Outcome outcome = screening.screen(current.name(), current.country());
        Beneficiary saved = beneficiaries.update(current.screened(outcome.status(), outcome.detail(),
                clock.instant()));
        audit(actor, saved, "RESCREENED", context);
        return saved;
    }

    @Override
    public Beneficiary review(Actor actor, long id, boolean confirmedMatch, String note, RequestContext context) {
        String trimmed = note == null ? null : note.trim().length() > 1000 ? note.trim().substring(0, 1000)
                : note.trim();
        Beneficiary saved = beneficiaries.update(load(actor.organizationId(), id)
                .review(confirmedMatch, actor.email(), trimmed, clock.instant()));
        audit(actor, saved, confirmedMatch ? "SCREENING_CONFIRMED" : "SCREENING_CLEARED", context);
        return saved;
    }

    @Override
    public IbanCheck checkIban(String iban) {
        Optional<Iban.Problem> problem = Iban.problem(iban);
        if (problem.isPresent()) {
            return new IbanCheck(false, Iban.normalize(iban), null, null, null, null, null, problem.get().code(),
                    problem.get().message());
        }
        Iban parsed = Iban.parse(iban);
        String nameAr = SaudiBanks.find(parsed.bankCode()).map(SaudiBanks.Bank::nameAr).orElse(null);
        return new IbanCheck(true, parsed.value(), parsed.formatted(), parsed.countryCode(), parsed.bankCode(),
                parsed.bankName(), nameAr, null, null);
    }

    private PayoutDetails validate(BeneficiaryCommand c) {
        // The amount is irrelevant for a beneficiary; a placeholder lets the row validator run.
        PayoutLineValidator.Result result = PayoutLineValidator.validate(new PayoutLine(1, null, c.name(), c.iban(),
                c.country(), c.currency(), "1", c.email(), c.reference()));
        if (!result.valid()) {
            throw new PayoutValidationException(result.errors());
        }
        return result.line().details();
    }

    private Beneficiary load(long org, long id) {
        return beneficiaries.findById(org, id).orElseThrow(() -> new NotFoundException("Beneficiary", id));
    }

    private void audit(Actor actor, Beneficiary b, String change, RequestContext context) {
        Map<String, String> details = new LinkedHashMap<>();
        details.put("change", change);
        details.put("screeningStatus", b.screeningStatus().name());
        details.put("ibanLast4", b.iban().substring(b.iban().length() - 4));
        audit.record(actor, AuditAction.BENEFICIARY_CHANGED, "BENEFICIARY", String.valueOf(b.id()), context, details);
    }
}
