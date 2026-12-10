package com.payops.payout.adapter.output.gateway;

import com.payops.payout.application.port.output.PayoutGateway;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Sandbox payout rail with deterministic outcomes chosen by the last two digits of the IBAN, so
 * demos and tests can exercise every path:
 * <ul>
 *     <li>{@code ...99}: rejected, ACCOUNT_CLOSED</li>
 *     <li>{@code ...98}: rejected, INVALID_ACCOUNT</li>
 *     <li>{@code ...97}: transient BANK_TIMEOUT on the first attempt, then accepted</li>
 *     <li>{@code ...96}: transient BANK_UNAVAILABLE on every attempt (exhausts the retries)</li>
 *     <li>anything else: accepted</li>
 * </ul>
 * Idempotent: a final answer is remembered per idempotency key and returned again on a re-send.
 * The external id is derived from the key, so it is stable even across restarts.
 */
@Slf4j
@Component
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(name = "payops.payouts.rail", havingValue = "simulated", matchIfMissing = true)
class SimulatedPayoutGateway implements PayoutGateway {

    private static final int MAX_REMEMBERED = 100_000;

    private final Map<String, Result> outcomes = new ConcurrentHashMap<>();
    private final Map<String, AtomicInteger> attempts = new ConcurrentHashMap<>();

    @Override
    public Result send(Instruction instruction) {
        Result known = outcomes.get(instruction.idempotencyKey());
        if (known != null) {
            return known;
        }
        int attempt = attempts.computeIfAbsent(instruction.idempotencyKey(), k -> new AtomicInteger())
                .incrementAndGet();
        String iban = instruction.iban();
        String tail = iban.length() >= 2 ? iban.substring(iban.length() - 2) : "";
        Result result = switch (tail) {
            case "99" -> Result.rejected("ACCOUNT_CLOSED", "The beneficiary account is closed");
            case "98" -> Result.rejected("INVALID_ACCOUNT", "The account does not exist at the beneficiary bank");
            case "97" -> {
                if (attempt == 1) {
                    throw new TransientFailure("BANK_TIMEOUT", "The beneficiary bank did not answer in time");
                }
                yield Result.accepted(externalId(instruction.idempotencyKey()));
            }
            case "96" -> throw new TransientFailure("BANK_UNAVAILABLE", "The beneficiary bank is unavailable");
            default -> Result.accepted(externalId(instruction.idempotencyKey()));
        };
        if (outcomes.size() > MAX_REMEMBERED) {
            // Outcomes are a pure function of the IBAN and ids of the key, so forgetting is safe.
            outcomes.clear();
        }
        outcomes.put(instruction.idempotencyKey(), result);
        attempts.remove(instruction.idempotencyKey());
        log.debug("Simulated payout {} {} {}: {}", instruction.endToEndId(), instruction.amount(),
                instruction.currency(), result.accepted() ? "accepted" : result.failureCode());
        return result;
    }

    static String externalId(String idempotencyKey) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(idempotencyKey.getBytes(StandardCharsets.UTF_8));
            return "SIMPO-" + HexFormat.of().formatHex(hash, 0, 8).toUpperCase(java.util.Locale.ROOT);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
