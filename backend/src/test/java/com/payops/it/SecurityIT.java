package com.payops.it;

import com.payops.audit.application.port.output.AuditRepository;
import com.payops.shared.adapter.persistence.TenantScope;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SecurityIT extends IntegrationTestBase {

    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    AuditRepository auditRepository;

    @Test
    void apiRequiresAuthentication() {
        assertThat(get("/api/v1/payments", null).status()).isEqualTo(401);
        assertThat(get("/api/v1/payments", "not-a-token").status()).isEqualTo(401);
    }

    @Test
    void wrongPasswordAndUnknownUserLookTheSame() {
        Tenant tenant = newTenant();
        Response wrong = post("/api/v1/auth/login", null,
                "{\"email\":\"" + tenant.email() + "\",\"password\":\"Wrong#Password1\"}");
        Response unknown = post("/api/v1/auth/login", null,
                "{\"email\":\"nobody-" + tenant.organizationId() + "@it.payops.test\",\"password\":\"Wrong#Password1\"}");
        assertThat(wrong.status()).isEqualTo(401);
        assertThat(unknown.status()).isEqualTo(401);
        assertThat(wrong.errorCode()).isEqualTo(unknown.errorCode());
    }

    @Test
    void apiDocsAreClosedOutsideTheDevProfile() {
        assertThat(get("/api-docs", null).status()).isIn(401, 403);
        assertThat(get("/swagger-ui.html", null).status()).isIn(401, 403);
    }

    @Test
    void healthIsPublicAndMetricsOnlyForTheLocalSidecar() {
        assertThat(get("/actuator/health", null).status()).isEqualTo(200);
        // Loopback without a proxy hop: the in-task metrics collector.
        assertThat(get("/actuator/prometheus", null).status()).isEqualTo(200);
        // Anything that came through a proxy is refused.
        assertThat(get("/actuator/prometheus", null, Map.of("X-Forwarded-For", "203.0.113.7")).status()).isEqualTo(401);
        assertThat(get("/actuator/metrics", null).status()).isEqualTo(401);
    }

    @Test
    void auditChainVerifiesAfterActivity() {
        Tenant tenant = newTenant();
        createProvider(tenant, "gw");
        Response verify = get("/api/v1/audit/verify", tenant.token());
        assertThat(verify.status()).isEqualTo(200);
        assertThat(verify.data()).containsEntry("intact", true);
        // No bucket in tests: the response says so instead of implying an anchor check.
        assertThat(verify.data()).containsEntry("anchor", "NOT_CONFIGURED");
    }

    @Test
    void chainHeadsMatchTheNewestEntryOfEachTenant() {
        Tenant tenant = newTenant();
        createProvider(tenant, "gw");
        Map<String, Object> newest = jdbc.queryForMap(
                "SELECT id, entry_hash FROM audit_logs WHERE organization_id = ? ORDER BY id DESC LIMIT 1",
                tenant.organizationId());
        // Background jobs run without a tenant scope and see every tenant (bypass setting).
        List<AuditRepository.ChainHead> heads = auditRepository.chainHeads();
        assertThat(heads).contains(new AuditRepository.ChainHead(tenant.organizationId(),
                ((Number) newest.get("id")).longValue(), (String) newest.get("entry_hash")));
    }

    @Test
    void auditTableIsAppendOnlyInTheDatabase() {
        Tenant tenant = newTenant();
        createProvider(tenant, "gw");
        long org = tenant.organizationId();
        // The runtime role has no UPDATE/DELETE grant; the triggers stop even the table owner.
        assertThatThrownBy(() -> jdbc.update("UPDATE audit_logs SET actor_email = 'x' WHERE organization_id = ?", org))
                .rootCause().message().containsAnyOf("append-only", "permission denied");
        assertThatThrownBy(() -> jdbc.update("DELETE FROM audit_logs WHERE organization_id = ?", org))
                .rootCause().message().containsAnyOf("append-only", "permission denied");
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO audit_logs (organization_id, action, outcome, entry_hash, hash_algorithm)
                VALUES (?, 'LOGIN_SUCCESS', 'SUCCESS', 'forged', 'SHA-256')""", org))
                .rootCause().hasMessageContaining("HMAC");
        assertThat(get("/api/v1/audit/verify", tenant.token()).data()).containsEntry("intact", true);
    }

    @Test
    void rowLevelSecurityConfinesConnectionsToTheirTenant() {
        Tenant a = newTenant();
        Tenant b = newTenant();
        createProvider(a, "gw-a");
        createProvider(b, "gw-b");
        String countB = "SELECT count(*) FROM providers WHERE organization_id = " + b.organizationId();
        try {
            TenantScope.tenant(a.organizationId());
            assertThat(jdbc.queryForObject(countB, Long.class)).as("tenant A cannot see B's rows").isZero();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM providers", Long.class)).isOne();
            assertThatThrownBy(() -> jdbc.update("UPDATE providers SET organization_id = ? WHERE organization_id = ?",
                    b.organizationId(), a.organizationId()))
                    .rootCause().hasMessageContaining("row-level security");

            TenantScope.none();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM providers", Long.class))
                    .as("no scope, no tenant rows").isZero();

            TenantScope.system();
            assertThat(jdbc.queryForObject(countB, Long.class)).as("background jobs see every tenant").isOne();
        } finally {
            TenantScope.clear();
        }
    }

    @Test
    void runtimeRoleCannotChangeTheSchema() {
        assertThatThrownBy(() -> jdbc.execute("ALTER TABLE audit_logs DISABLE TRIGGER ALL"))
                .rootCause().hasMessageContaining("must be owner");
        assertThatThrownBy(() -> jdbc.execute("ALTER TABLE payments DISABLE ROW LEVEL SECURITY"))
                .rootCause().hasMessageContaining("must be owner");
    }

    @Test
    void duplicateUserEmailGetsAGenericError() {
        Tenant a = newTenant();
        Tenant b = newTenant();
        Response response = post("/api/v1/users", b.token(),
                "{\"email\":\"" + a.email() + "\",\"fullName\":\"Copy Cat\",\"role\":\"ANALYST\"}");
        assertThat(response.status()).isEqualTo(409);
        assertThat(response.errorCode()).isEqualTo("EMAIL_UNAVAILABLE");
        assertThat(response.body()).doesNotContain("exists");
    }

    @Test
    void parallelSignInsOfOneUserAllSucceed() throws Exception {
        Tenant tenant = newTenant();
        String body = "{\"email\":\"" + tenant.email() + "\",\"password\":\"" + PASSWORD + "\"}";
        List<Integer> statuses = inParallel(8, () -> post("/api/v1/auth/login", null, body).status());
        assertThat(statuses).containsOnly(200);
    }

    @Test
    void parallelFailedSignInsAreAllCounted() throws Exception {
        Tenant tenant = newTenant();
        String body = "{\"email\":\"" + tenant.email() + "\",\"password\":\"wrong-password-1A!\"}";
        List<Integer> statuses = inParallel(3, () -> post("/api/v1/auth/login", null, body).status());
        assertThat(statuses).containsOnly(401);
        assertThat(users.findByEmail(tenant.email()).orElseThrow().failedLoginAttempts()).isEqualTo(3);
    }

    private static List<Integer> inParallel(int count, java.util.function.Supplier<Integer> call) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(count);
        try {
            List<CompletableFuture<Integer>> calls = new java.util.ArrayList<>();
            for (int i = 0; i < count; i++) {
                calls.add(CompletableFuture.supplyAsync(call, pool));
            }
            return calls.stream().map(CompletableFuture::join).toList();
        } finally {
            pool.shutdown();
        }
    }
}
