# Service level objectives

PayOps360 measures its SLOs at the Application Load Balancer, where users feel them.
Target-side metrics (`HTTPCode_Target_5XX_Count`, `RequestCount`, `TargetResponseTime`)
count every request the console and the API serve. The thresholds live in
`infra/modules/environment/observability.tf` (`local.slo`).

| SLO | Target | Window | Error budget |
|---|---|---|---|
| Availability | 99.9 % of requests are not 5xx | 30 days, rolling | 0.1 %, about 43 minutes of full outage a month |
| Latency | p95 response time < 500 ms | 5-minute periods | Alarm after 15 minutes above target |

4xx responses (validation errors, 401, 403, 429) are the client's problem and do not
consume the error budget.

## Alerting: multi-window burn rate

A burn rate of 1 spends exactly the monthly budget in 30 days. The alarms fire only when
both a long and a short window burn too fast. The long window proves the problem is real;
the short window proves it is still happening, so the alarm clears soon after a fix.

| Alarm | Long window | Short window | Burn rate | Budget spent before it fires |
|---|---|---|---|---|
| `payops360-<env>-slo-availability-fast-burn` | 1 h | 5 min | 14.4 | 2 % |
| `payops360-<env>-slo-availability-slow-burn` | 6 h | 30 min | 6 | 5 % |
| `payops360-<env>-slo-latency-p95` | 15 min (3 × 5 min) | | | |

Every alarm notifies the `payops360-<env>-ops` SNS topic (`alarm_email`). For what to
do, see [RUNBOOK.md](RUNBOOK.md).

## Error budget policy

- **Budget left:** ship as normal.
- **Under 25 % left:** only fixes, and changes that reduce risk, go to production.
- **Budget spent:** freeze feature releases until the 30-day window recovers. Write a
  postmortem for every incident that spent more than 20 % of the budget.

## Load test

`loadtest/` holds a Gatling simulation that checks the same targets before a release:
p95 < 500 ms, p99 < 2 s and fewer than 0.1 % failed requests. See
[loadtest/README.md](../loadtest/README.md).

## Dashboard

CloudWatch dashboard `payops360-<env>` shows availability against the SLO line, p95
latency against target, 5xx counts, database pool waits, reconciliation jobs, security
events and live connections. Application metrics arrive in the `PayOps360` namespace
through the ADOT collector sidecar; traces go to AWS X-Ray (10 % sampled by default,
`OTEL_TRACES_SAMPLER_RATIO`).
