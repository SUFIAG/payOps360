package com.payops.payout.adapter.output.gateway;

import com.payops.payout.application.port.output.PayoutGateway;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Bank host-to-host rail: an item is handed to the bank file job (it becomes SUBMITTED) and paid
 * once the bank's pain.002 says so. Nothing leaves the system here, so a re-send is harmless.
 */
@Component
@ConditionalOnProperty(name = "payops.payouts.rail", havingValue = "bank-h2h")
class BankH2hPayoutGateway implements PayoutGateway {

    @Override
    public Result send(Instruction instruction) {
        return Result.pending(null);
    }
}
