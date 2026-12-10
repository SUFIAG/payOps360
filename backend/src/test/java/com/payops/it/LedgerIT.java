package com.payops.it;

import com.payops.ledger.application.port.input.LedgerPostingUseCase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Double-entry ledger: automatic postings, manual entries, reversals, period lock and database invariants. */
class LedgerIT extends IntegrationTestBase {

    @Autowired
    LedgerPostingUseCase posting;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    PlatformTransactionManager txManager;

    private String ingest(Tenant tenant, String amount, String outcome) {
        Response payment = post("/api/v1/payments", tenant.token(), """
                {"amount":%s,"currency":"SAR","providerCode":"gw","customerRef":"CUS-L","method":"BANK_TRANSFER",
                 "country":"SA","outcome":"%s"}""".formatted(amount, outcome));
        assertThat(payment.status()).as(payment.body()).isEqualTo(201);
        return (String) payment.data().get("reference");
    }

    private void postNow() {
        posting.postPending(clock.instant().plusSeconds(1));
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> balanceRow(Tenant tenant, String code) {
        Response tb = get("/api/v1/ledger/trial-balance?currency=SAR", tenant.token());
        assertThat(tb.status()).as(tb.body()).isEqualTo(200);
        assertThat(tb.data().get("balanced")).isEqualTo(true);
        return ((List<Map<String, Object>>) tb.data().get("rows")).stream()
                .filter(r -> code.equals(r.get("accountCode"))).findFirst().orElse(Map.of());
    }

    private static BigDecimal amount(Map<String, Object> row, String field) {
        Object v = row.get(field);
        return v == null ? BigDecimal.ZERO : new BigDecimal(v.toString());
    }

    @Test
    void settledPaymentIsPostedOnceAndTrialBalanceBalances() {
        Tenant tenant = newTenant();
        createProvider(tenant, "gw");
        String reference = ingest(tenant, "250.00", "SETTLED");
        postNow();
        postNow(); // a second run must not post again

        Response entries = get("/api/v1/ledger/entries?sourceRef=" + reference, tenant.token());
        assertThat(entries.status()).as(entries.body()).isEqualTo(200);
        assertThat(entries.body()).contains("PAYMENT_CAPTURE").contains("PAYMENT_SETTLE");
        assertThat(((Number) entries.data().get("totalItems")).intValue()).isEqualTo(2);

        assertThat(amount(balanceRow(tenant, "1000"), "balance")).isEqualByComparingTo("250");
        assertThat(amount(balanceRow(tenant, "1100"), "balance")).isEqualByComparingTo("0");
        assertThat(amount(balanceRow(tenant, "4000"), "balance")).isEqualByComparingTo("250");

        // Another tenant sees none of it.
        Tenant other = newTenant();
        Response foreign = get("/api/v1/ledger/entries?sourceRef=" + reference, other.token());
        assertThat(((Number) foreign.data().get("totalItems")).intValue()).isZero();
    }

    @Test
    void succeededRefundIsPostedAgainstProviderClearing() {
        Tenant tenant = newTenant();
        createProvider(tenant, "gw");
        String reference = ingest(tenant, "300", "SETTLED");
        Response refund = post("/api/v1/payments/" + reference + "/refunds", tenant.token(),
                "{\"amount\":100,\"reason\":\"Customer returned one item\"}");
        assertThat(refund.status()).as(refund.body()).isEqualTo(201);
        Number refundId = (Number) refund.data().get("id");
        String checker = "checker-" + java.util.UUID.randomUUID().toString().substring(0, 8) + "@it.payops.test";
        users.save(com.payops.identity.domain.User.register(tenant.organizationId(), checker, "IT Checker",
                passwordHasher.hash(PASSWORD), com.payops.identity.domain.Role.ADMIN, false, clock.instant()));
        String checkerToken = (String) post("/api/v1/auth/login", null,
                "{\"email\":\"" + checker + "\",\"password\":\"" + PASSWORD + "\"}").data().get("accessToken");
        Response approved = post("/api/v1/refunds/" + refundId + "/approve", checkerToken, "{}");
        assertThat(approved.data().get("status")).as(approved.body()).isEqualTo("SUCCEEDED");
        postNow();

        assertThat(amount(balanceRow(tenant, "4100"), "debit")).isEqualByComparingTo("100");
        assertThat(amount(balanceRow(tenant, "1100"), "balance")).isEqualByComparingTo("-100");
        assertThat(get("/api/v1/ledger/entries?kind=REFUND", tenant.token()).body())
                .contains("refund:" + refundId);
    }

    @Test
    void captureUndoneByFailureIsReversed() {
        Tenant tenant = newTenant();
        createProvider(tenant, "gw");
        String reference = ingest(tenant, "80", "CAPTURED");
        postNow();
        assertThat(amount(balanceRow(tenant, "1100"), "balance")).isEqualByComparingTo("80");

        Response failed = post("/api/v1/payments/" + reference + "/status", tenant.token(),
                "{\"status\":\"FAILED\",\"reason\":\"Capture voided\",\"failureCode\":\"VOID\"}");
        assertThat(failed.status()).as(failed.body()).isEqualTo(200);
        postNow();

        assertThat(amount(balanceRow(tenant, "1100"), "balance")).isEqualByComparingTo("0");
        assertThat(amount(balanceRow(tenant, "4000"), "balance")).isEqualByComparingTo("0");
        assertThat(get("/api/v1/ledger/entries?kind=REVERSAL", tenant.token()).body()).contains(reference);
    }

    @Test
    void manualEntryReversalAndPeriodLock() {
        Tenant tenant = newTenant();
        Response account = post("/api/v1/ledger/accounts", tenant.token(),
                "{\"code\":\"3000\",\"name\":\"Owner capital\",\"type\":\"EQUITY\"}");
        assertThat(account.status()).as(account.body()).isEqualTo(201);

        Response unbalanced = post("/api/v1/ledger/entries", tenant.token(), """
                {"description":"Bad","lines":[{"account":"1000","currency":"SAR","debit":100},
                 {"account":"3000","currency":"SAR","credit":90}]}""");
        assertThat(unbalanced.status()).isEqualTo(422);
        assertThat(unbalanced.errorCode()).isEqualTo("LEDGER_UNBALANCED");

        Response entry = post("/api/v1/ledger/entries", tenant.token(), """
                {"description":"Capital injection","lines":[{"account":"1000","currency":"SAR","debit":1000},
                 {"account":"3000","currency":"SAR","credit":1000}]}""");
        assertThat(entry.status()).as(entry.body()).isEqualTo(201);
        long id = ((Number) entry.data().get("id")).longValue();
        assertThat(amount(balanceRow(tenant, "3000"), "balance")).isEqualByComparingTo("1000");

        Response reversal = post("/api/v1/ledger/entries/" + id + "/reverse", tenant.token(),
                "{\"reason\":\"Posted to the wrong period\"}");
        assertThat(reversal.status()).as(reversal.body()).isEqualTo(201);
        assertThat(amount(balanceRow(tenant, "3000"), "balance")).isEqualByComparingTo("0");
        Response again = post("/api/v1/ledger/entries/" + id + "/reverse", tenant.token(), "{\"reason\":\"again\"}");
        assertThat(again.status()).isEqualTo(409);

        LocalDate yesterday = LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC).minusDays(1);
        Response lock = put("/api/v1/ledger/period-lock", tenant.token(),
                "{\"lockedThrough\":\"" + yesterday + "\"}");
        assertThat(lock.status()).as(lock.body()).isEqualTo(200);
        Response backdated = post("/api/v1/ledger/entries", tenant.token(), """
                {"description":"Late","effectiveAt":"%sT10:00:00Z","lines":[
                 {"account":"1000","currency":"SAR","debit":5},{"account":"3000","currency":"SAR","credit":5}]}"""
                .formatted(yesterday));
        assertThat(backdated.status()).isEqualTo(409);
        assertThat(backdated.errorCode()).isEqualTo("LEDGER_PERIOD_LOCKED");
        Response backwards = put("/api/v1/ledger/period-lock", tenant.token(),
                "{\"lockedThrough\":\"" + yesterday.minusDays(5) + "\"}");
        assertThat(backwards.status()).isEqualTo(409);
    }

    @Test
    void databaseRefusesUnbalancedOrEditedEntries() {
        Tenant tenant = newTenant();
        post("/api/v1/ledger/entries", tenant.token(), """
                {"description":"Seed","lines":[{"account":"1000","currency":"SAR","debit":1},
                 {"account":"4000","currency":"SAR","credit":1}]}""");
        long org = tenant.organizationId();
        Long bank = jdbc.queryForObject("SELECT id FROM ledger_accounts WHERE organization_id = ? AND code = '1000'",
                Long.class, org);
        Long sales = jdbc.queryForObject("SELECT id FROM ledger_accounts WHERE organization_id = ? AND code = '4000'",
                Long.class, org);
        TransactionTemplate tx = new TransactionTemplate(txManager);

        assertThatThrownBy(() -> tx.executeWithoutResult(s -> {
            Long entry = jdbc.queryForObject("""
                    INSERT INTO ledger_entries (organization_id, kind, description, effective_at, posted_by_email)
                    VALUES (?, 'MANUAL', 'Raw', now(), 'it@test') RETURNING id""", Long.class, org);
            jdbc.update("INSERT INTO ledger_lines (organization_id, entry_id, account_id, currency, debit) "
                    + "VALUES (?, ?, ?, 'SAR', 10)", org, entry, bank);
            jdbc.update("INSERT INTO ledger_lines (organization_id, entry_id, account_id, currency, credit) "
                    + "VALUES (?, ?, ?, 'SAR', 9)", org, entry, sales);
        })).hasMessageContaining("does not balance");

        assertThatThrownBy(() -> jdbc.update("UPDATE ledger_lines SET debit = 2 WHERE organization_id = ? AND debit = 1",
                org)).hasMessageContaining("append-only");
        assertThatThrownBy(() -> jdbc.update("DELETE FROM ledger_entries WHERE organization_id = ?", org))
                .hasMessageContaining("append-only");
    }
}
