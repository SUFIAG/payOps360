package com.payops.it;

import com.payops.shared.adapter.retention.DataRetentionJob;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.LocalDate;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;

class DataRetentionIT extends IntegrationTestBase {

    private static final String PAYMENT = """
            {"amount":%s,"currency":"SAR","providerCode":"gw","customerRef":"CUS-IT","method":"BANK_TRANSFER","country":"SA"}""";

    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    DataRetentionJob retention;

    @Test
    void partitionsExistAheadAndExpiredDataIsRemoved() {
        LocalDate month = LocalDate.now(ZoneOffset.UTC).withDayOfMonth(1);
        String ahead = "payment_events_y%dm%02d".formatted(month.plusMonths(3).getYear(), month.plusMonths(3).getMonthValue());

        Tenant tenant = newTenant();
        createProvider(tenant, "gw");
        String oldRef = (String) post("/api/v1/payments", tenant.token(), PAYMENT.formatted("10")).data().get("reference");
        String newRef = (String) post("/api/v1/payments", tenant.token(), PAYMENT.formatted("11")).data().get("reference");
        jdbc.update("UPDATE payments SET created_at = now() - interval '400 days' WHERE reference = ?", oldRef);

        // A login attempt two years old, in its own (old) monthly partition.
        LocalDate twoYearsAgo = month.minusYears(2);
        String oldPartition = jdbc.queryForObject("SELECT payops_create_month_partition('login_attempts', ?)",
                String.class, twoYearsAgo);
        jdbc.update("INSERT INTO login_attempts (email, success, attempted_at) VALUES ('old@it.test', false, ?)",
                java.sql.Timestamp.valueOf(twoYearsAgo.plusDays(3).atStartOfDay()));

        retention.run();

        assertThat(jdbc.queryForObject("SELECT to_regclass(?) IS NOT NULL", Boolean.class, ahead))
                .as("partitions created %d months ahead", 3).isTrue();
        assertThat(jdbc.queryForObject("SELECT to_regclass(?) IS NULL", Boolean.class, oldPartition))
                .as("expired login_attempts partition dropped").isTrue();
        assertThat(count("SELECT count(*) FROM payments WHERE reference = ?", oldRef)).isZero();
        assertThat(count("SELECT count(*) FROM payments WHERE reference = ?", newRef)).isOne();
        assertThat(count("SELECT count(*) FROM payment_events e JOIN payments p ON p.id = e.payment_id "
                + "WHERE p.reference = ?", newRef)).isPositive();
        assertThat(count("SELECT count(*) FROM audit_logs WHERE organization_id = ?", tenant.organizationId()))
                .as("audit is never purged").isPositive();
    }

    private long count(String sql, Object arg) {
        Long n = jdbc.queryForObject(sql, Long.class, arg);
        return n == null ? 0 : n;
    }
}
