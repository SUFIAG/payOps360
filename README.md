# PayOps360 — AI-Native Payment Operations Command Center

PayOps360 gives payment operations teams one real-time view of every payment, provider and corridor. An AI layer detects anomalies, correlates incidents, explains root causes, scores risk, recommends routing and answers questions in plain language.

**Built for:**
- cross-border remittance operators;
- PSPs and payment facilitators;
- digital banks and EMIs;
- high-volume merchants.

See the [BRD](docs/BRD.md) for scope, target audience and differentiation.

| Doc | Contents |
|---|---|
| [docs/BRD.md](docs/BRD.md) | Problem, target customers and personas, scope, AI capabilities, NFRs, KPIs |
| [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) | Hexagonal modular monolith, module map, ports, jobs, frontend structure |
| [docs/SECURITY.md](docs/SECURITY.md) | MFA, sessions, lockout, RBAC, audit chain, AI governance, production checklist |

## Tech stack

- **Backend:** Java 17, Spring Boot 4.2 (Spring Framework 7, Spring Security 7, Jackson 3), Spring Security, JPA + JDBC, PostgreSQL, Flyway, ShedLock, jjwt, Anthropic Java SDK (Claude), ArchUnit
- **Frontend:** Next.js 16, React 19, TypeScript, Tailwind CSS v4, TanStack Query, Zustand, ECharts, Framer Motion

## Quick start (local)

**Windows, one click:** double-click `start_payops360.bat` in the repository root. It does the following:
- checks Java, Node and PostgreSQL;
- installs the frontend packages on the first run;
- starts the API (dev profile, port 8417) and the console (port 3417) in their own windows;
- waits until both answer, then opens the browser.

Run `stop_payops360.bat` to stop both. Defaults: database password `postgres` and demo admin password `PayOps#Admin2026`; set `DB_PASSWORD` or `PAYOPS_ADMIN_PASSWORD` before running to change them.

Manual start, any OS:

Prerequisites: JDK 17+, Maven 3.9+, Node 20+, PostgreSQL 14+ with an empty database `payops360`.

```bash
# 1. Backend (dev profile seeds a demo tenant and starts the live traffic simulator)
cd backend
export PAYOPS_ADMIN_PASSWORD='<choose a local password>'   # dev only; see below
DB_PASSWORD=postgres mvn spring-boot:run -Dspring-boot.run.profiles=dev   # http://localhost:8417  (Swagger: /swagger-ui.html)

# 2. Frontend
cd frontend
npm install
npm run dev                                       # http://localhost:3417
```

The backend refuses to start without an explicit profile. Use `dev` only on a laptop: it turns on published keys, a seeded admin, self-signup, Swagger and a dev mailbox. Deployments must set `SPRING_PROFILES_ACTIVE=prod`.

Sign in at <http://localhost:3417> as `admin@payops360.io` with the password you set in `PAYOPS_ADMIN_PASSWORD`. If you did not set it, the backend generates one and prints it once in the log when it first seeds the demo tenant. No password is published in this repository.

The demo tenant also has these users, all with the same dev password:
- `ops@payops360.io` (Operations Manager)
- `analyst@payops360.io` (Analyst)
- `support@payops360.io` (Support)
- `auditor@payops360.io` (Auditor)

The demo tenant has MFA optional so you can explore quickly. Enable MFA under **Security**; production tenants default to mandatory MFA.

### Enable generative AI (Claude)

```bash
export ANTHROPIC_API_KEY=sk-ant-...      # optional; default model claude-opus-5-5 (override with PAYOPS_AI_MODEL)
```

Without a key, every AI feature still works on the built-in deterministic insight engine.

### Demo scenario

The simulator streams about 40 payments per minute. Every 30 minutes, at minutes 20 to 28, the `checkout` provider degrades. Watch the following happen live:
- AI anomaly alerts;
- automatic incident correlation;
- the health score dropping;
- reroute recommendations.

Open the incident and click **Investigate with AI**.

### Tests

```bash
cd backend && ./mvnw test                  # unit, security and ArchUnit architecture tests
cd backend && ./mvnw verify                # + integration tests on real PostgreSQL (Testcontainers, needs Docker)
#   no Docker? point them at an empty local database instead:
#   PAYOPS_IT_DB_URL=jdbc:postgresql://localhost:5432/payops360_it PAYOPS_IT_DB_PASSWORD=... ./mvnw verify
#   (migrations run as postgres; the tests connect as a generated non-owner role, so RLS applies)
cd frontend && npm run lint && npm run typecheck
cd frontend && npx playwright install chromium && PAYOPS_ADMIN_PASSWORD=... npm run test:e2e
                                           # browser E2E against a running dev stack (E2E_BASE_URL, default :3417)
cd loadtest && ./mvnw gatling:test -Demail=... -Dpassword=... -Dprovider=...
                                           # SLO load test; see loadtest/README.md
PAYOPS_ADMIN_PASSWORD=... node scripts/smoke-test.mjs   # 58 API checks against a running dev backend
pwsh scripts/reset-dev-db.ps1              # recreate the local dev database (re-seeded on next start)
```

CI (GitHub Actions) runs all of the above on every pull request, plus CodeQL (SAST),
Trivy dependency, image and IaC scans, gitleaks and dependency review.

### Run everything in Docker

```bash
PAYOPS_ADMIN_PASSWORD='<choose one>' docker compose up --build   # http://localhost:3417
```

## Deployment

Staging and production run on AWS (ECS Fargate, RDS PostgreSQL, Secrets Manager, AWS Backup),
defined in Terraform under `infra/`. Releases: push to `main` deploys to staging; production is a
manual, reviewer-approved promotion of the same images. See [docs/DEPLOYMENT.md](docs/DEPLOYMENT.md).

## Configuration (environment)

| Variable | Purpose |
|---|---|
| `DB_URL`, `DB_USERNAME`, `DB_PASSWORD` | PostgreSQL connection. With a separate migration user, `DB_USERNAME` is the least-privilege runtime login; the API creates it after migrating. |
| `SPRING_FLYWAY_USER`, `SPRING_FLYWAY_PASSWORD` | Optional schema owner for migrations (RDS master user in AWS). Unset: migrations use `DB_USERNAME`. |
| `SPRING_FLYWAY_ENABLED` | `false` when migrations run separately (AWS): the API then only checks that the schema is current. Run migrations with `java -jar payops360.jar migrate` (needs `DB_URL`, `SPRING_FLYWAY_USER/PASSWORD`, `DB_USERNAME/PASSWORD`). |
| `AUDIT_ANCHOR_BUCKET`, `AUDIT_ANCHOR_PREFIX` | S3 bucket (Object Lock) receiving hourly audit chain anchors; prefix default `anchors`. Empty: anchoring off. |
| `REDIS_ENABLED`, `REDIS_HOST`, `REDIS_PORT`, `REDIS_AUTH_TOKEN`, `REDIS_TLS` | Shared rate limits and live-event fan-out across API instances (default off: in-memory, single instance) |
| `JWT_SECRET` | Base64 HMAC key (≥ 256 bits; required outside dev) |
| `DATA_ENCRYPTION_KEY` | Base64 AES-256 key for MFA secrets (required outside dev) |
| `AUDIT_HMAC_KEYS` | `<keyId>:<base64 256-bit key>[,...]` sealing the audit chain; first key seals, the rest verify (required outside dev) |
| `ALLOWED_ORIGINS` | CORS allow-list |
| `SPRING_PROFILES_ACTIVE` | Required: `prod` for deployments, `dev` for local work. The API refuses to start without it. |
| `TRUSTED_PROXIES` | Java regex of proxy addresses whose `X-Forwarded-For` is trusted (default loopback) |
| `PAYOPS_ADMIN_PASSWORD` | Dev profile only: password of the seeded demo users |
| `ANTHROPIC_API_KEY`, `PAYOPS_AI_MODEL` | Optional generative AI |
| `PAYOPS_PORT` | API port (default 8417) |
| `PAYOPS_ENVIRONMENT` | `environment` tag on metrics and traces |
| `OTEL_EXPORT_ENABLED`, `OTEL_EXPORTER_OTLP_TRACES_ENDPOINT`, `OTEL_TRACES_SAMPLER_RATIO` | OpenTelemetry trace export (default off; endpoint `http://localhost:4318/v1/traces`; sampling 0.1) |
| `LOG_FORMAT` | `ecs` or `logstash` for structured JSON logs; empty for plain text |
| `BACKEND_URL` | Frontend → API proxy target (default `http://localhost:8417`) |
