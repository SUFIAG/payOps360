package com.payops.it;

import com.payops.identity.domain.Role;
import com.payops.identity.domain.User;
import com.payops.schedule.application.port.input.ScheduleRunnerUseCase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class ScheduledPaymentsIT extends IntegrationTestBase {

    @Autowired
    ScheduleRunnerUseCase runner;
    @Autowired
    JdbcTemplate jdbc;

    private String body(String startDate) {
        return """
                {"name":"IT supplier","amount":125.5,"currency":"SAR","method":"BANK_TRANSFER","providerCode":"gw",
                 "customerRef":"CUS-SCHED","description":"Recurring supplies","country":"SA",
                 "rule":{"frequency":"DAILY","startDate":"%s","timeOfDay":"23:59"}}""".formatted(startDate);
    }

    private long create(Tenant tenant) {
        createProvider(tenant, "gw");
        String tomorrow = LocalDate.now(ZoneId.of("Asia/Riyadh")).plusDays(1).toString();
        Response created = post("/api/v1/schedules", tenant.token(), body(tomorrow));
        assertThat(created.status()).as(created.body()).isEqualTo(201);
        assertThat(created.data().get("status")).isEqualTo("ACTIVE");
        assertThat(created.data().get("upcoming")).asList().hasSize(5);
        return ((Number) created.data().get("id")).longValue();
    }

    @Test
    void runNowCreatesThePaymentAndRecordsTheRun() {
        Tenant tenant = newTenant();
        long id = create(tenant);

        Response run = post("/api/v1/schedules/" + id + "/run-now", tenant.token(), "{}");
        assertThat(run.status()).as(run.body()).isEqualTo(200);
        assertThat(run.data().get("status")).isEqualTo("SUCCEEDED");
        String reference = (String) run.data().get("paymentReference");

        Response payment = get("/api/v1/payments/" + reference, tenant.token());
        assertThat(payment.status()).isEqualTo(200);
        assertThat(payment.body()).contains("CUS-SCHED").contains("SCH-" + id + "-");

        Response runs = get("/api/v1/schedules/" + id + "/runs", tenant.token());
        assertThat(runs.status()).isEqualTo(200);
        assertThat(runs.body()).contains(reference).contains("MANUAL");
        Response detail = get("/api/v1/schedules/" + id, tenant.token());
        assertThat(((Number) detail.data().get("occurrencesRun")).intValue()).isEqualTo(1);
    }

    @Test
    void theRunnerExecutesDueSchedulesOnceAndSkipsOlderMissedOccurrences() throws Exception {
        Tenant tenant = newTenant();
        long id = create(tenant);
        // Pretend the service was down for three days: the stored next run lies in the past.
        jdbc.update("UPDATE payment_schedules SET next_run_at = next_run_at - interval '4 days', start_date = start_date - 4 WHERE id = ?", id);

        runner.runDue();
        runner.runDue();

        List<Map<String, Object>> runs = waitForRuns(tenant, id);
        assertThat(runs).filteredOn(r -> "SUCCEEDED".equals(r.get("status"))).hasSize(1);
        assertThat(runs).filteredOn(r -> "SKIPPED".equals(r.get("status"))).hasSizeGreaterThanOrEqualTo(2);
        Integer payments = jdbc.queryForObject(
                "SELECT count(*) FROM payments WHERE organization_id = ? AND idempotency_key LIKE ?", Integer.class,
                tenant.organizationId(), "sched-" + id + "-%");
        assertThat(payments).isEqualTo(1);
        Response detail = get("/api/v1/schedules/" + id, tenant.token());
        assertThat(detail.data().get("nextRunAt")).isNotNull();
    }

    @Test
    void schedulesAreTenantIsolated() {
        Tenant a = newTenant();
        Tenant b = newTenant();
        long id = create(a);

        assertThat(get("/api/v1/schedules/" + id, b.token()).status()).isEqualTo(404);
        assertThat(post("/api/v1/schedules/" + id + "/pause", b.token(), "{}").status()).isEqualTo(404);
        Response list = get("/api/v1/schedules", b.token());
        assertThat(list.status()).isEqualTo(200);
        assertThat(((Number) list.data().get("totalItems")).intValue()).isZero();
    }

    @Test
    void readersCannotManageSchedules() {
        Tenant tenant = newTenant();
        long id = create(tenant);
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String email = "analyst-" + suffix + "@it.payops.test";
        users.save(User.register(tenant.organizationId(), email, "IT Analyst", passwordHasher.hash(PASSWORD),
                Role.ANALYST, false, clock.instant()));
        Response login = post("/api/v1/auth/login", null,
                "{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}");
        String token = (String) login.data().get("accessToken");

        assertThat(get("/api/v1/schedules", token).status()).isEqualTo(200);
        assertThat(get("/api/v1/schedules/" + id, token).status()).isEqualTo(200);
        assertThat(post("/api/v1/schedules", token, body("2030-01-01")).status()).isEqualTo(403);
        assertThat(post("/api/v1/schedules/" + id + "/run-now", token, "{}").status()).isEqualTo(403);
        assertThat(post("/api/v1/schedules/" + id + "/cancel", token, "{}").status()).isEqualTo(403);
    }

    @Test
    void lifecycleAndPreview() {
        Tenant tenant = newTenant();
        long id = create(tenant);
        assertThat(post("/api/v1/schedules/" + id + "/pause", tenant.token(), "{\"reason\":\"hold\"}").data()
                .get("status")).isEqualTo("PAUSED");
        assertThat(post("/api/v1/schedules/" + id + "/resume", tenant.token(), "{}").data().get("status"))
                .isEqualTo("ACTIVE");
        assertThat(post("/api/v1/schedules/" + id + "/cancel", tenant.token(), "{}").data().get("status"))
                .isEqualTo("CANCELLED");
        Response again = post("/api/v1/schedules/" + id + "/resume", tenant.token(), "{}");
        assertThat(again.status()).isEqualTo(409);

        Response preview = post("/api/v1/schedules/preview", tenant.token(), """
                {"rule":{"frequency":"MONTHLY","dayOfMonth":31,"startDate":"2030-01-01","timeOfDay":"09:00",
                 "timeZone":"Asia/Riyadh"}}""");
        assertThat(preview.status()).as(preview.body()).isEqualTo(200);
        assertThat(preview.data().get("occurrences")).asList()
                .startsWith("2030-01-31T06:00:00Z", "2030-02-28T06:00:00Z");
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> waitForRuns(Tenant tenant, long id) throws InterruptedException {
        List<Map<String, Object>> items = List.of();
        for (int i = 0; i < 20; i++) {
            Response runs = get("/api/v1/schedules/" + id + "/runs", tenant.token());
            items = (List<Map<String, Object>>) runs.data().get("items");
            if (items.stream().anyMatch(r -> "SUCCEEDED".equals(r.get("status")))) {
                return items;
            }
            Thread.sleep(250);
        }
        return items;
    }
}
