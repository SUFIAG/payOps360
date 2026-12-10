package com.payops.it;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Settlement import goes through the durable PostgreSQL job queue: the job is written with
 * the batch, a worker claims it, matching completes, and the job is marked DONE.
 */
class ReconciliationQueueIT extends IntegrationTestBase {

    @Autowired
    JdbcTemplate jdbc;

    private static String q(String text) {
        return (char) 34 + text + (char) 34;
    }

    /** A provider with a few succeeded payments, so the sample settlement file has rows. */
    private String settlementCsv(Tenant tenant) {
        createProvider(tenant, "gw");
        for (int i = 0; i < 5; i++) {
            Response payment = post("/api/v1/payments", tenant.token(), """
                    {"amount":%d,"currency":"SAR","providerCode":"gw","customerRef":"CUS-IT","method":"BANK_TRANSFER","country":"SA"}"""
                    .formatted(100 + i));
            String reference = (String) payment.data().get("reference");
            for (String status : new String[]{"AUTHORIZED", "CAPTURED", "SETTLED"}) {
                Response moved = post("/api/v1/payments/" + reference + "/status", tenant.token(),
                        "{" + q("status") + ":" + q(status) + "}");
                assertThat(moved.status()).as(moved.body()).isEqualTo(200);
            }
        }
        Response sample = get("/api/v1/reconciliation/providers/gw/sample-csv", tenant.token());
        assertThat(sample.status()).as(sample.body()).isEqualTo(200);
        return sample.body();
    }

    @Test
    void importedBatchIsMatchedThroughTheDurableQueue() throws InterruptedException {
        Tenant tenant = newTenant();
        Response upload = upload("/api/v1/reconciliation/batches", tenant.token(), Map.of("provider", "gw"),
                "settlement.csv", settlementCsv(tenant));
        assertThat(upload.status()).as(upload.body()).isEqualTo(202);
        String reference = (String) upload.data().get("reference");
        Long batchId = jdbc.queryForObject("SELECT id FROM settlement_batches WHERE reference = ? AND organization_id = ?",
                Long.class, reference, tenant.organizationId());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM recon_jobs WHERE batch_id = ?", Long.class, batchId))
                .as("job written with the batch").isOne();

        String status = null;
        Instant deadline = Instant.now().plus(Duration.ofSeconds(60));
        while (Instant.now().isBefore(deadline)) {
            status = (String) get("/api/v1/reconciliation/batches/" + reference, tenant.token()).data().get("status");
            if ("COMPLETED".equals(status) || "FAILED".equals(status)) {
                break;
            }
            Thread.sleep(500);
        }
        assertThat(status).isEqualTo("COMPLETED");
        assertThat(jdbc.queryForObject("SELECT status FROM recon_jobs WHERE batch_id = ?", String.class, batchId))
                .isEqualTo("DONE");
    }

    @Test
    void resubmittingAnOpenBatchIsANoOpAndExpiredLeasesAreReclaimed() {
        Tenant tenant = newTenant();
        String csv = settlementCsv(tenant);
        String reference = (String) upload("/api/v1/reconciliation/batches", tenant.token(), Map.of("provider", "gw"),
                "settlement.csv", csv).data().get("reference");
        Long batchId = jdbc.queryForObject("SELECT id FROM settlement_batches WHERE reference = ?", Long.class, reference);

        // Simulate a worker that died mid-run: RUNNING with an expired lease.
        jdbc.update("UPDATE recon_jobs SET status = 'RUNNING', locked_by = 'dead-node', "
                + "locked_until = now() - interval '1 minute' WHERE batch_id = ?", batchId);
        jdbc.update("""
                INSERT INTO recon_jobs (organization_id, batch_id) VALUES (?, ?)
                ON CONFLICT (batch_id) WHERE status IN ('QUEUED', 'RUNNING') DO NOTHING""",
                tenant.organizationId(), batchId);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM recon_jobs WHERE batch_id = ?", Long.class, batchId))
                .as("one open job per batch").isOne();

        Instant deadline = Instant.now().plus(Duration.ofSeconds(60));
        String jobStatus = null;
        while (Instant.now().isBefore(deadline)) {
            jobStatus = jdbc.queryForObject("SELECT status FROM recon_jobs WHERE batch_id = ?", String.class, batchId);
            if ("DONE".equals(jobStatus)) {
                break;
            }
            try {
                Thread.sleep(500);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
        assertThat(jobStatus).as("expired lease reclaimed by a live worker").isEqualTo("DONE");
        assertThat(jdbc.queryForObject("SELECT locked_by FROM recon_jobs WHERE batch_id = ?", String.class, batchId))
                .isNull();
    }
}
