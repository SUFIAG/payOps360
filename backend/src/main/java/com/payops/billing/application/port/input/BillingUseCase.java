package com.payops.billing.application.port.input;

import com.payops.billing.domain.Plan;
import com.payops.billing.domain.Statement;
import com.payops.billing.domain.Usage;
import com.payops.shared.application.Actor;
import com.payops.shared.application.RequestContext;

import java.time.Instant;
import java.time.YearMonth;
import java.util.List;

/**
 * Plans, the organisation's subscription, its usage and monthly statements.
 */
public interface BillingUseCase {

    List<Plan> plans();

    Overview overview(Actor actor);

    Overview changePlan(Actor actor, String planCode, RequestContext context);

    /** The statement of a month: frozen if the month is closed, otherwise computed to date. */
    Statement statement(Actor actor, YearMonth month);

    /** Statements frozen so far, newest first. */
    List<Statement> history(Actor actor);

    /** Marks a statement export in the audit trail. */
    void recordStatementExport(Actor actor, YearMonth month, RequestContext context);

    record Overview(Plan plan, YearMonth period, Instant periodStart, Instant periodEnd, String timeZone,
                    Usage usage, Statement estimate) {
    }
}
