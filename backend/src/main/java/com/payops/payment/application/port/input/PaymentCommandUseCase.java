package com.payops.payment.application.port.input;

import com.payops.payment.domain.PaymentMethod;
import com.payops.payment.domain.PaymentStatus;
import com.payops.shared.application.Actor;
import com.payops.shared.application.RequestContext;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;

public interface PaymentCommandUseCase {

    /**
     * Records a payment reported by a provider or merchant system. Calls with
     * the same idempotency key and the same request return the original payment
     * instead of creating a duplicate. The same key with a different request is
     * rejected with IDEMPOTENCY_KEY_REUSED (422); a concurrent duplicate gets
     * IDEMPOTENCY_IN_PROGRESS (409).
     */
    IngestResult ingest(Actor actor, IngestCommand command, RequestContext context);

    PaymentView changeStatus(Actor actor, String reference, StatusChangeCommand command, RequestContext context);

    PaymentView retry(Actor actor, String reference, RequestContext context);

    /**
     * Applies a compliance decision on a sanctions-screening hit. A confirmed match marks the
     * payment CONFIRMED_MATCH and, while it is in flight, moves it to CANCELLED (or FAILED when
     * cancelling is not allowed from its state); a payment that can do neither keeps its status.
     * A cleared payment (no open hits left) goes from POTENTIAL_MATCH to CLEAR.
     */
    ScreeningDecisionResult applyScreeningDecision(Actor actor, String reference, boolean confirmedMatch,
                                                   RequestContext context);

    /**
     * @param counterpartyName optional payer/payee name, used only for sanctions screening and
     *                         never stored on the payment
     * @param cardBin          optional first 6-8 card digits, used only by the fraud rules and never
     *                         stored on the payment
     * @param customerEmail    optional customer e-mail; only its domain is used by the fraud lists and
     *                         it is never stored on the payment
     */
    record IngestCommand(String idempotencyKey, String merchantReference, BigDecimal amount, String currency,
                         String providerCode, String customerRef, PaymentMethod method, String cardLast4,
                         String country, PaymentStatus initialOutcome, String failureCode, String failureMessage,
                         Integer latencyMs, String counterpartyName, String cardBin, String customerEmail) {

        /** Without fraud-only inputs (card BIN, customer e-mail). */
        public IngestCommand(String idempotencyKey, String merchantReference, BigDecimal amount, String currency,
                             String providerCode, String customerRef, PaymentMethod method, String cardLast4,
                             String country, PaymentStatus initialOutcome, String failureCode,
                             String failureMessage, Integer latencyMs, String counterpartyName) {
            this(idempotencyKey, merchantReference, amount, currency, providerCode, customerRef, method, cardLast4,
                    country, initialOutcome, failureCode, failureMessage, latencyMs, counterpartyName, null, null);
        }

        /** Without a counterparty name (callers that predate screening). */
        public IngestCommand(String idempotencyKey, String merchantReference, BigDecimal amount, String currency,
                             String providerCode, String customerRef, PaymentMethod method, String cardLast4,
                             String country, PaymentStatus initialOutcome, String failureCode,
                             String failureMessage, Integer latencyMs) {
            this(idempotencyKey, merchantReference, amount, currency, providerCode, customerRef, method, cardLast4,
                    country, initialOutcome, failureCode, failureMessage, latencyMs, null);
        }

        /**
         * SHA-256 over every field that shapes the payment. A replay with the same
         * Idempotency-Key but a different fingerprint is rejected, not silently replayed.
         * Amounts are compared by value, so 10.5 and 10.50 match. The counterparty name is
         * appended only when present, so fingerprints stored before it existed stay valid.
         */
        public String fingerprint() {
            String canonical = String.join("",
                    String.valueOf(merchantReference),
                    amount == null ? "null" : amount.stripTrailingZeros().toPlainString(),
                    currency == null ? "null" : currency.toUpperCase(Locale.ROOT),
                    String.valueOf(providerCode), String.valueOf(customerRef), String.valueOf(method),
                    String.valueOf(cardLast4), country == null ? "null" : country.toUpperCase(Locale.ROOT),
                    String.valueOf(initialOutcome), String.valueOf(failureCode), String.valueOf(failureMessage),
                    String.valueOf(latencyMs))
                    + (counterpartyName == null ? "" : "|counterparty:" + counterpartyName)
                    + (cardBin == null ? "" : "|bin:" + cardBin)
                    + (customerEmail == null ? "" : "|email:" + customerEmail.toLowerCase(Locale.ROOT));
            try {
                byte[] digest = MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8));
                return HexFormat.of().formatHex(digest);
            } catch (NoSuchAlgorithmException e) {
                throw new IllegalStateException("SHA-256 unavailable", e);
            }
        }
    }

    /**
     * Applies a fraud reviewer's decision to a payment held for review. Approving lifts the hold
     * (the payment continues from its current status). Declining lifts the hold and fails the
     * payment with FRAUD_DECLINED when it is still in flight. Both are idempotent on a payment
     * that is no longer held.
     */
    FraudHoldResult resolveFraudHold(Actor actor, String reference, boolean approve, String note,
                                     RequestContext context);

    /** @param note what happened to the payment, in plain words */
    record FraudHoldResult(PaymentView payment, boolean statusChanged, String note) {
    }

    record StatusChangeCommand(PaymentStatus status, String reason, String failureCode, String failureMessage,
                               Integer latencyMs) {
    }

    record IngestResult(PaymentView payment, boolean replayed) {
    }

    /** @param note what happened to the payment, in plain words */
    record ScreeningDecisionResult(PaymentView payment, boolean statusChanged, String note) {
    }
}
