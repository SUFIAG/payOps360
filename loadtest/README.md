# Load test

A Gatling simulation (`src/test/java/payops/ApiLoadSimulation.java`) of operator console
traffic and payment ingestion against the API. The SLOs of
[docs/SLO.md](../docs/SLO.md) are its pass/fail assertions. The build fails when one of
them fails:
- p95 below 500 ms;
- p99 below 2 s;
- fewer than 0.1 % failed requests per request type, sign-in included.

## Traffic

- **Operators** (`users`, default 20) sign in, then browse with think time: payments 30 %,
  analytics 20 %, alerts 15 %, incidents 10 %, providers 10 %, reconciliation 10 %, audit 5 %.
- **Ingest feed** posts payments at `ingestPerSec` (default 20), each with a unique
  `Idempotency-Key`.
- Ramp-up of 30 seconds; each virtual user then runs for `minutes` (default 5).

## Prerequisites

1. A **test tenant**, never production data. Ingested payments stay in the tenant.
2. An ADMIN user in that tenant **without MFA**, and an active provider. Pass the
   provider's code as `-Dprovider=...`.
3. Raise the API rate limits on the target for the duration of the test. All virtual
   users share one account, and parallel sign-ins come from one IP:
   ```
   PAYOPS_SECURITY_RATE_LIMIT_API_PER_USER_PER_MINUTE=100000
   PAYOPS_SECURITY_RATE_LIMIT_LOGIN_PER_IP_PER_MINUTE=10000
   ```
   Restore the defaults afterwards.

## Run

```bash
cd loadtest
./mvnw gatling:test \
  -DbaseUrl=http://localhost:8417 \
  -Demail=loadtest-admin@example.com -Dpassword='...' \
  -Dprovider=<provider code> \
  -Dusers=20 -DingestPerSec=20 -Dminutes=5
```

The HTML report is written to `target/gatling/apiloadsimulation-<timestamp>/index.html`.

## Reference result

Local dev stack (one API instance, local PostgreSQL), 20 operators, 20 ingests per
second, 1 minute steady state:

| Metric | Value |
|---|---|
| Requests | 3,125 |
| Throughput | 20.8 per second |
| p95 | 9 ms |
| p99 | 153 ms |
| Failed requests | 0 |

Run it against staging before you size production. Local numbers do not include the
network, TLS or the load balancer.
