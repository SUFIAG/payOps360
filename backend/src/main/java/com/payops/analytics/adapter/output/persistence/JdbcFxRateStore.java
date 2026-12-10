package com.payops.analytics.adapter.output.persistence;

import com.payops.analytics.application.port.output.FxRateStore;
import com.payops.analytics.domain.FxFeed;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * {@code fx_rates} is global reference data (no tenant column, no row-level security).
 */
@Component
@RequiredArgsConstructor
class JdbcFxRateStore implements FxRateStore {

    private final JdbcTemplate jdbc;

    @Override
    @Transactional
    public void save(FxFeed feed, Instant fetchedAt) {
        List<Object[]> rows = new ArrayList<>();
        Date asOf = Date.valueOf(feed.asOf());
        Timestamp fetched = Timestamp.from(fetchedAt);
        feed.perUsd().forEach((code, rate) -> rows.add(new Object[]{code, rate, asOf, feed.source(), fetched}));
        jdbc.batchUpdate("""
                INSERT INTO fx_rates (currency, per_usd, as_of, source, fetched_at) VALUES (?, ?, ?, ?, ?)
                ON CONFLICT (currency, as_of) DO UPDATE
                SET per_usd = EXCLUDED.per_usd, source = EXCLUDED.source, fetched_at = EXCLUDED.fetched_at""", rows);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<FxFeed> latest() {
        Map<String, BigDecimal> rates = new HashMap<>();
        LocalDate[] day = {null};
        String[] source = {null};
        jdbc.query("""
                SELECT currency, per_usd, as_of, source FROM fx_rates
                WHERE as_of = (SELECT max(as_of) FROM fx_rates)""", rs -> {
            rates.put(rs.getString("currency"), rs.getBigDecimal("per_usd"));
            day[0] = rs.getDate("as_of").toLocalDate();
            source[0] = rs.getString("source");
        });
        return rates.isEmpty() ? Optional.empty() : Optional.of(new FxFeed(day[0], rates, source[0]));
    }
}
