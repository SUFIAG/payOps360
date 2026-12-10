package com.payops.payout.application.port.output;

import java.math.BigDecimal;

/**
 * Sends one credit transfer to the payout provider. Implementations must be idempotent on
 * {@link Instruction#idempotencyKey()}: sending the same key again returns the first outcome
 * and never pays twice.
 */
public interface PayoutGateway {

    /**
     * @return the provider's final answer for the instruction
     * @throws TransientFailure when the provider could not be reached or asked to retry later
     */
    Result send(Instruction instruction);

    record Instruction(String idempotencyKey, long organizationId, String batchReference, String endToEndId,
                       String beneficiaryName, String iban, String country, BigDecimal amount, String currency,
                       String remittance) {
    }

    /**
     * {@code accepted} false is a permanent rejection with a failure code and reason. {@code pending} true:
     * handed over to an asynchronous rail (bank file); the final answer arrives later.
     */
    record Result(boolean accepted, String externalId, String failureCode, String failureReason, boolean pending) {

        public static Result accepted(String externalId) {
            return new Result(true, externalId, null, null, false);
        }

        public static Result rejected(String code, String reason) {
            return new Result(false, null, code, reason, false);
        }

        public static Result pending(String externalId) {
            return new Result(true, externalId, null, null, true);
        }
    }

    class TransientFailure extends RuntimeException {

        private final String code;

        public TransientFailure(String code, String message) {
            super(message);
            this.code = code;
        }

        public String code() {
            return code;
        }
    }
}
