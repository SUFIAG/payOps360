package com.payops.billing.application.service;

import com.payops.billing.application.port.input.StatementFreezeUseCase;
import com.payops.billing.application.port.output.BillingRepository;
import com.payops.billing.application.port.output.PaymentGateway;
import com.payops.billing.application.port.output.TenantDirectory;
import com.payops.billing.domain.BillingPeriod;
import com.payops.billing.domain.Statement;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import java.time.Clock;

/**
 * Freezes last month's statement for every organisation, once. Seats are a point-in-time
 * figure: a frozen statement records the seats in use when it was frozen.
 */
@Slf4j
@Service
public class StatementFreezeService implements StatementFreezeUseCase {

    private final BillingService billingService;
    private final BillingRepository billing;
    private final TenantDirectory tenants;
    private final ObjectProvider<PaymentGateway> gateway;
    private final Clock clock;

    public StatementFreezeService(BillingService billingService, BillingRepository billing, TenantDirectory tenants,
                                  ObjectProvider<PaymentGateway> gateway, Clock clock) {
        this.billingService = billingService;
        this.billing = billing;
        this.tenants = tenants;
        this.gateway = gateway;
        this.clock = clock;
    }

    /** @return number of statements frozen by this run */
    @Override
    public int freezeClosedMonths() {
        int frozen = 0;
        for (long org : tenants.activeOrganizationIds()) {
            try {
                BillingPeriod closed = BillingPeriod.containing(clock.instant(), tenants.timeZone(org)).previous();
                if (billing.frozenStatement(org, closed.month()).isPresent()) {
                    continue;
                }
                Statement statement = billingService.compute(org, closed).asFrozen();
                if (billing.freeze(org, statement)) {
                    frozen++;
                    PaymentGateway collector = gateway.getIfAvailable();
                    if (collector != null) {
                        log.info("Statement {} for organisation {} sent for collection: {}", closed.month(), org,
                                collector.collect(org, statement));
                    }
                }
            } catch (RuntimeException e) {
                log.error("Could not freeze the statement of organisation {}", org, e);
            }
        }
        return frozen;
    }
}
