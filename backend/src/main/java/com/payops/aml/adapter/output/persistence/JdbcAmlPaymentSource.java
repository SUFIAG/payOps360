package com.payops.aml.adapter.output.persistence;

import com.payops.aml.application.port.output.AmlPaymentSource;
import com.payops.aml.domain.MonitoredPayment;
import com.payops.analytics.domain.FxRates;
import com.payops.payment.domain.PaymentScreeningStatus;
import com.payops.payment.domain.PaymentStatus;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Read-only SQL over the payments and screening_hits tables. Monitoring scans many rows in
 * change order, which the payment module's ports do not offer; this adapter never writes them.
 * Amounts are converted to SAR at the platform FX rates (unknown currencies are taken at par, so
 * a missing rate never hides a payment from the thresholds).
 */
@Component
@RequiredArgsConstructor
class JdbcAmlPaymentSource implements AmlPaymentSource {

    private static final String COLUMNS = "id, organization_id, reference, customer_ref, amount, currency, country, "
            + "status, screening_status, created_at, status_changed_at, updated_at, method";

    private final JdbcTemplate jdbc;

    private static final RowMapper<MonitoredPayment> ROW = (rs, n) -> {
        BigDecimal amount = rs.getBigDecimal("amount");
        String currency = rs.getString("currency");
        String screening = rs.getString("screening_status");
        return new MonitoredPayment(rs.getLong("id"), rs.getLong("organization_id"), rs.getString("reference"),
                rs.getString("customer_ref"), amount, currency, toSar(amount, currency), rs.getString("country"),
                PaymentStatus.valueOf(rs.getString("status")),
                screening == null ? null : PaymentScreeningStatus.valueOf(screening),
                instant(rs.getTimestamp("created_at")), instant(rs.getTimestamp("status_changed_at")),
                instant(rs.getTimestamp("updated_at")), rs.getString("method"));
    };

    @Override
    public List<MonitoredPayment> changedSince(Instant afterAt, long afterId, Instant until, int limit) {
        return jdbc.query("SELECT " + COLUMNS + " FROM payments WHERE (updated_at, id) > (?, ?) AND updated_at <= ? "
                + "ORDER BY updated_at, id LIMIT ?", ROW, Timestamp.from(afterAt), afterId, Timestamp.from(until), limit);
    }

    @Override
    public List<MonitoredPayment> customerPayments(long organizationId, String customerRef, Instant from, Instant to,
                                                   int limit) {
        return jdbc.query("SELECT " + COLUMNS + " FROM payments WHERE organization_id = ? AND customer_ref = ? "
                        + "AND created_at >= ? AND created_at <= ? ORDER BY created_at, id LIMIT ?", ROW,
                organizationId, customerRef, Timestamp.from(from), Timestamp.from(to), limit);
    }

    @Override
    public Optional<Instant> previousActivity(long organizationId, String customerRef, Instant before, long excludeId) {
        Timestamp latest = jdbc.queryForObject("SELECT max(created_at) FROM payments WHERE organization_id = ? "
                        + "AND customer_ref = ? AND created_at < ? AND id <> ?", Timestamp.class, organizationId,
                customerRef, Timestamp.from(before), excludeId);
        return Optional.ofNullable(latest).map(Timestamp::toInstant);
    }

    @Override
    public List<String> screeningHits(long organizationId, String paymentReference) {
        return jdbc.query("SELECT list_source, list_ref FROM screening_hits WHERE organization_id = ? "
                        + "AND payment_reference = ? AND status IN ('OPEN', 'CONFIRMED') ORDER BY id LIMIT 20",
                (rs, n) -> rs.getString("list_source") + ":" + rs.getString("list_ref"), organizationId,
                paymentReference);
    }

    @Override
    public List<MonitoredPayment> byReferences(long organizationId, Collection<String> references) {
        if (references.isEmpty()) {
            return List.of();
        }
        return jdbc.query(con -> {
            var ps = con.prepareStatement("SELECT " + COLUMNS + " FROM payments WHERE organization_id = ? "
                    + "AND reference = ANY (?) ORDER BY created_at, id LIMIT 1000");
            ps.setLong(1, organizationId);
            ps.setArray(2, con.createArrayOf("varchar", references.toArray()));
            return ps;
        }, ROW);
    }

    static BigDecimal toSar(BigDecimal amount, String currency) {
        if (amount == null || "SAR".equals(currency)) {
            return amount;
        }
        Map<String, BigDecimal> perUsd = FxRates.perUsd();
        BigDecimal rate = perUsd.get(currency);
        BigDecimal sar = perUsd.get("SAR");
        if (rate == null || sar == null || rate.signum() == 0) {
            return amount;
        }
        return amount.multiply(sar).divide(rate, 4, RoundingMode.HALF_UP);
    }

    private static Instant instant(Timestamp ts) {
        return ts == null ? null : ts.toInstant();
    }
}
