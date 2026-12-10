package com.payops.billing.application.service;

import com.payops.audit.application.port.input.AuditTrail;
import com.payops.audit.domain.AuditAction;
import com.payops.audit.domain.AuditEntry;
import com.payops.audit.domain.AuditOutcome;
import com.payops.billing.application.port.input.BillingUseCase;
import com.payops.billing.application.port.output.BillingRepository;
import com.payops.billing.application.port.output.TenantDirectory;
import com.payops.billing.application.port.output.UsageSource;
import com.payops.billing.domain.BillingPeriod;
import com.payops.billing.domain.Plan;
import com.payops.billing.domain.Statement;
import com.payops.billing.domain.Usage;
import com.payops.billing.domain.UsageMetric;
import com.payops.shared.application.Actor;
import com.payops.shared.application.RequestContext;
import com.payops.shared.domain.DomainException;
import com.payops.shared.domain.NotFoundException;
import com.payops.shared.domain.QuotaExceededException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class BillingService implements BillingUseCase {

    private final BillingRepository billing;
    private final PlanResolver plans;
    private final UsageSource usage;
    private final TenantDirectory tenants;
    private final AuditTrail auditTrail;
    private final Clock clock;

    @Override
    public List<Plan> plans() {
        return billing.activePlans();
    }

    @Override
    public Overview overview(Actor actor) {
        long org = actor.organizationId();
        ZoneId zone = tenants.timeZone(org);
        BillingPeriod period = BillingPeriod.containing(clock.instant(), zone);
        Plan plan = plans.current(org);
        Usage current = usage(org, period);
        return new Overview(plan, period.month(), period.start(), period.end(), zone.getId(), current,
                Statement.compute(period.month(), plan, current));
    }

    @Override
    @Transactional
    public Overview changePlan(Actor actor, String planCode, RequestContext context) {
        String code = planCode == null ? "" : planCode.trim().toUpperCase(Locale.ROOT);
        Plan target = billing.plan(code).filter(p -> billing.activePlans().contains(p))
                .orElseThrow(() -> new NotFoundException("Plan", code));
        Plan current = plans.current(actor.organizationId());
        if (current.code().equals(target.code())) {
            throw new DomainException("PLAN_UNCHANGED", "The organisation is already on the " + code + " plan");
        }
        // A downgrade must fit the seats in use; AI tokens and payments only affect what follows.
        Long seatLimit = target.limitOf(UsageMetric.SEATS);
        long seats = usage.seatsInUse(actor.organizationId());
        if (seatLimit != null && seats > seatLimit) {
            throw new QuotaExceededException(UsageMetric.SEATS.name(), seatLimit, "The " + code + " plan allows "
                    + seatLimit + " users but " + seats + " are in use. Disable users before downgrading.");
        }
        Instant now = clock.instant();
        billing.switchPlan(actor.organizationId(), target.code(), now, actor.email());
        auditTrail.record(new AuditEntry(actor.organizationId(), actor.userId(), actor.email(),
                AuditAction.SUBSCRIPTION_CHANGED, "PLAN", target.code(), AuditOutcome.SUCCESS, context.ipAddress(),
                context.userAgent(), Map.of("from", current.code(), "to", target.code()), now));
        return overview(actor);
    }

    @Override
    public Statement statement(Actor actor, YearMonth month) {
        long org = actor.organizationId();
        ZoneId zone = tenants.timeZone(org);
        YearMonth currentMonth = BillingPeriod.containing(clock.instant(), zone).month();
        if (month.isAfter(currentMonth)) {
            throw new DomainException("PERIOD_IN_FUTURE", "No statement exists for a future month");
        }
        return billing.frozenStatement(org, month).orElseGet(() -> compute(org, new BillingPeriod(month, zone)));
    }

    @Override
    public List<Statement> history(Actor actor) {
        return billing.frozenStatements(actor.organizationId());
    }

    @Override
    @Transactional
    public void recordStatementExport(Actor actor, YearMonth month, RequestContext context) {
        auditTrail.record(new AuditEntry(actor.organizationId(), actor.userId(), actor.email(),
                AuditAction.BILLING_STATEMENT_EXPORTED, "BILLING_STATEMENT", month.toString(), AuditOutcome.SUCCESS,
                context.ipAddress(), context.userAgent(), Map.of(), clock.instant()));
    }

    /** Statement of a period with the plan in force at its end (plan changes are not prorated). */
    Statement compute(long organizationId, BillingPeriod period) {
        Instant planInstant = period.end().isAfter(clock.instant()) ? clock.instant() : period.end().minusMillis(1);
        return Statement.compute(period.month(), plans.at(organizationId, planInstant), usage(organizationId, period));
    }

    private Usage usage(long organizationId, BillingPeriod period) {
        Instant to = period.end().isAfter(clock.instant()) ? clock.instant() : period.end();
        return new Usage(usage.paymentsCreated(organizationId, period.start(), to),
                usage.aiTokens(organizationId, period.start(), to),
                usage.seatsInUse(organizationId));
    }
}
