# On-call and incident response

## Rota

- One primary and one secondary engineer per week, Sunday 09:00 to Sunday 09:00 Asia/Riyadh.
- Hand-over: a 15-minute call on Sunday. Review open incidents, alarms that fired, and any risky change planned for the week.
- Paging: CloudWatch alarms go to the SNS topic `payops360-<env>-alarms`. Subscribe the on-call phone (SMS or a paging tool such as PagerDuty or Opsgenie). Production pages; staging emails only.

## Severity

| Severity | Meaning | Response | Status page |
|---|---|---|---|
| SEV1 | Payments cannot be ingested or the console is down for all tenants; data loss or a security breach | Acknowledge in 5 min, all hands | Incident within 15 min, update every 30 min |
| SEV2 | One major function down (webhooks, payouts, refunds) or one large tenant affected | Acknowledge in 15 min | Incident within 30 min |
| SEV3 | Degraded performance, workaround exists | Next business hours | Optional |
| SEV4 | Cosmetic or single-user issue | Backlog | No |

## During an incident

1. Acknowledge the page. Open an incident channel named `inc-<yyyymmdd>-<topic>`.
2. Assign roles: **incident lead** (decides), **operator** (hands on keyboard), **communications** (status page and customers).
3. Post to the status page (**Operations & Status › New incident**) in English and, when possible, Arabic.
4. Follow the alarm's section in `docs/RUNBOOK.md`.
5. Mitigate first (roll back, scale out, fail over a provider by turning off its routing rule), find the root cause later.
6. Resolve the status-page incident with a one-line cause.

## After the incident

- SEV1/SEV2: blameless post-mortem within 5 business days. Timeline, impact (tenants, payments, minutes), root cause, action items with owners.
- Any personal-data breach: the DPO decides on notification to SDAIA within 72 hours under PDPL (see `docs/COMPLIANCE.md`). SAMA-regulated customers are told within their contractual window.
- File the post-mortem as SOC 2 evidence (CC7.4, CC7.5).

## Escalation

1. Primary on-call
2. Secondary on-call (after 15 minutes without acknowledgement)
3. Engineering lead
4. CTO (SEV1 only, or any security incident)
