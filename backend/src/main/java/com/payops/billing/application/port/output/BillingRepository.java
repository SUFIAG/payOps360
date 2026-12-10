package com.payops.billing.application.port.output;

import com.payops.billing.domain.Plan;
import com.payops.billing.domain.Statement;
import com.payops.billing.domain.Subscription;

import java.time.Instant;
import java.time.YearMonth;
import java.util.List;
import java.util.Optional;

public interface BillingRepository {

    List<Plan> activePlans();

    Optional<Plan> plan(String code);

    Optional<Subscription> currentSubscription(long organizationId);

    /** The subscription in effect at {@code instant}, if any. */
    Optional<Subscription> subscriptionAt(long organizationId, Instant instant);

    /** Ends the current subscription (if any) at {@code at} and starts {@code planCode}. */
    void switchPlan(long organizationId, String planCode, Instant at, String changedBy);

    Optional<Statement> frozenStatement(long organizationId, YearMonth month);

    List<Statement> frozenStatements(long organizationId);

    /** Stores a statement once; returns false if that month was already frozen. */
    boolean freeze(long organizationId, Statement statement);
}
