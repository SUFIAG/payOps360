# Operations runbook

What to do when an alarm fires. Every alarm goes to the `payops360-<env>-ops` SNS topic.
Start from the CloudWatch dashboard `payops360-<env>`. Every API response carries an
`X-Correlation-Id`. Search the backend log group (`/payops360/<env>/backend`) for it, or
search X-Ray by the trace id that appears in each log line.

For deployment, secrets and database restore, see [DEPLOYMENT.md](DEPLOYMENT.md). For
the SLO targets, see [SLO.md](SLO.md).

---

## SLO: availability burn (`slo-availability-fast-burn`, `slo-availability-slow-burn`)

Too many 5xx responses. Fast burn means you have hours, not days.

1. Was there a deploy in the last hour? If the 5xx started with it, roll back: run
   *Deploy* for production with the previous SHA.
2. Are the ECS services healthy? Check *running* against *desired* count and stopped-task
   reasons (out of memory, failed health check, secret not found).
3. Is the database healthy? Check RDS CPU, connections and free storage, and the
   *pool waits* widget. Constant pool waits mean the API is waiting for connections.
4. Find the failing endpoint: CloudWatch Logs Insights on the backend log group:
   ```
   fields @timestamp, @message | filter @message like /ERROR/ | sort @timestamp desc | limit 50
   ```
5. If one tenant or one provider causes it, contain it there (disable the provider, or
   ask the tenant to pause its integration) while the fix is prepared.

## SLO: latency (`slo-latency-p95`)

1. Check the *pool waits* and RDS CPU widgets first. Slow queries are the usual cause.
2. RDS Performance Insights: find the top SQL by load. A new query without an index after
   a release is the common case.
3. Check ECS CPU. If the tasks are saturated, scale the backend service out
   (`desired_count`) and raise the default in Terraform afterwards.
4. Check the nightly retention job (02:30 UTC). It deletes in batches of 5,000 rows and
   should not hold locks for long. If it overlaps with the problem, look for
   `Retention:` lines in the log.

## `email-enumeration`

More than 20 `EMAIL_UNAVAILABLE` events in one hour. Someone is inviting or creating users
with addresses that already exist, possibly to learn which addresses use PayOps360.

1. Find the tenant and actor: open the audit trail of the affected tenants, action
   `EMAIL_UNAVAILABLE`. The address is masked in the audit entry.
2. Each tenant has a budget of 10 such collisions per rolling 24 hours. After that, every
   invite and create in the tenant returns 429. One noisy tenant cannot probe further.
3. If the actor is not doing legitimate onboarding (for example, a bulk import of an old
   staff list), disable the user and revoke their sessions, then contact the tenant's
   administrator.

## `token-reuse`

A refresh token was presented after it had been rotated. The whole session family is
already revoked. This can be token theft.

1. Find the `TOKEN_REUSE_DETECTED` entry in the tenant's audit trail: user, IP and user agent.
2. If the IP or user agent is unknown to the user, treat it as a compromised account:
   reset the password and MFA, and revoke all sessions.
3. A single event right after a browser crash or network failure is usually benign.

## `recon-jobs-failed`

A reconciliation job failed 5 times (backoff 1, 2, 4, 8 minutes) and stopped. The settlement
batch stays unmatched until an operator acts.

1. Find the job and its last error. Connect as the migration user (the schema owner sees
   every tenant):
   ```sql
   SELECT id, organization_id, batch_id, attempts, last_error, updated_at
   FROM recon_jobs WHERE status = 'FAILED' ORDER BY updated_at DESC;
   ```
2. Fix the cause (for example, a malformed settlement file: ask the tenant to upload a
   corrected file; a database problem: fix it first).
3. To retry the same batch:
   ```sql
   UPDATE recon_jobs SET status = 'QUEUED', attempts = 0, run_after = now(),
                         last_error = NULL, updated_at = now()
   WHERE id = <job id> AND status = 'FAILED';
   ```
   A worker picks it up within a few seconds.

## `audit-anchor-failed`

The hourly job could not write audit chain anchors to the Object Lock bucket. The chains
are still sealed in the database, but nothing new is anchored outside it.

1. Find the error: search the backend log group for `Audit anchoring failed`.
2. Usual causes: the task role lost `s3:PutObject` or `kms:GenerateDataKey`; the bucket
   policy or KMS key policy changed; S3 is unreachable from the private subnets.
3. Once fixed, the next run (minute 5 of the hour) anchors every chain that grew. Nothing
   needs to be replayed.

## Deploy: migration task failed

The *Deploy* workflow stops before the API rollout when the migration task does not exit
with 0. The running API is not affected.

1. Read the task's log: backend log group, stream prefix `migrate`.
2. On PostgreSQL, Flyway runs each migration in a transaction. A failed migration is
   rolled back and not recorded, so nothing is half-applied. Fix the migration in a new
   commit and deploy again.
3. If the API was started anyway (for example by hand), it refuses to start with
   `Database schema is at version ... but this release needs ...`.

## `redis-fallback`

Rate limiting cannot reach Redis (ElastiCache) and fell back to per-task budgets.

- Impact: rate limits still apply, but per task instead of shared. With 3 tasks, a client
  can get up to 3 times its budget. The live event stream reaches only clients connected
  to the task that produced the event, so some users see updates late (on their next
  page load).
- Check the ElastiCache replication group: status, CPU, memory, and whether a failover is
  running. A failover normally ends within a minute.
- Check the security groups if this started after an infrastructure change: the backend
  must reach the cache on port 6379.
- No restart is needed. Each request tries Redis again.

## Backup job failed

See [DEPLOYMENT.md § Backups and restore](DEPLOYMENT.md#4-backups-and-restore).

## Audit chain broken

`GET /api/v1/audit/verify` returns `intact: false` with `firstBrokenEntryId`.

Rows cannot be changed or deleted through the application. The table has
append-only triggers, and the runtime role has no `UPDATE`/`DELETE` grant. A break
therefore means one of these:
- someone with schema-owner access changed the data;
- the HMAC key used for those rows is missing from `AUDIT_HMAC_KEYS`, for example after a
  rotation that dropped the old key;
- a restore left out part of the chain.

1. Treat it as a security incident. Preserve the database (take a snapshot) before you
   investigate.
2. Look at `anchor` in the response:
   - `MISMATCH`: the database no longer holds the anchored entry with the anchored seal.
     The chain was rewritten or truncated after it was anchored. This needs schema-owner
     access, and the HMAC key if the chain is otherwise consistent.
   - `NOT_REACHED`: the chain breaks before the anchored entry.
3. Check `key_id` of the broken entry and confirm that key is still in `AUDIT_HMAC_KEYS`.
4. Compare the entry with the same entry in a backup from before the break, and with the
   anchors in the `payops360-<env>-audit-anchors-<account>` bucket under
   `anchors/org-<id>/`. Each anchor holds the entry id and seal at that hour. Look for an
   unexpected newest anchor too, which points to stolen task credentials.

## Nightly retention job

Runs at 02:30 UTC on one task (ShedLock `data-retention`). It creates monthly partitions
3 months ahead and drops expired ones. A warning `rows landed in <table>_default` means rows
arrived with a time outside the prepared partitions (clock skew or very old imported
data). The rows are never dropped automatically; find and fix the source.

## Payout batch stuck in PROCESSING

Symptom: a batch stays `PROCESSING` for more than 30 minutes, or items sit in `RETRY`.

1. Open **Payouts › batch**. Items in `RETRY` show `nextAttemptAt` and the last failure code.
2. If every item fails with the same provider code, the provider is down: check **Providers** and the provider's own status page. Retries continue on their own with back-off.
3. If items are `FAILED` with `BENEFICIARY_BLOCKED`, a sanctions review blocked the beneficiary. Nothing to retry; tell the requester.
4. Never re-create a batch to "push it through": the end-to-end IDs would differ and the bank could pay twice. Export pain.001 again instead if the bank asks.

## Scheduled payments not running

1. Check **Scheduled payments › schedule › Run history**. `SKIPPED` rows after an outage are expected: only the latest missed run is paid.
2. A schedule auto-pauses after repeated failures (`pauseReason`). Fix the cause (provider, amount limits), then **Resume**.
3. If no schedule runs at all, check the `schedule-runner` log lines in CloudWatch and that only one API task holds the scheduler lock.

## Fraud review queue growing

1. Open **Fraud Review › Review queue**. Sort by score; approve or decline with a note.
2. If one rule causes most cases, switch it to `SHADOW` in **Rules** and publish. Shadow rules keep scoring but never hold payments.
3. Use **Back-test last 30 days** before publishing a threshold change.

## AML case past SLA

1. **AML Monitoring › Past SLA only**. Assign every unassigned case.
2. Escalated cases need a second person to close or report (four-eyes). The escalating analyst cannot do it.
3. File the STR with the FIU, then record the FIU reference with **Record STR as filed**. Export the XML for your records.

## Public status page

Platform operator only (**Operations & Status**). Post an incident within 15 minutes of a SEV1/SEV2 (see `docs/ONCALL.md`), update at least every 30 minutes, and resolve with a short cause. Use a component override only when the automatic probe is wrong.

## WAF blocked-request spike

Alarm `payops360-<env>-waf-blocked-spike`: more than 500 requests blocked in 5 minutes.

1. AWS console › WAF › Web ACLs › `payops360-<env>` › Sampled requests. Find which rule matched and from which IPs.
2. One or a few IPs on `auth-flood` or `ip-flood`, or a reputation list: an attack that the WAF is stopping. Check the API `email-enumeration` and `token-reuse` alarms. Nothing else to do unless it lasts more than an hour; then add the IPs to a block rule.
3. Many customer IPs on one managed rule, and customers report errors: a false positive. Override that rule to COUNT in `infra/modules/environment/waf.tf` and apply. Open a ticket to tune it.

## GuardDuty finding

A finding with severity 7 or more pages on-call through EventBridge.

1. Read the finding in the GuardDuty console: resource, action, remote IP.
2. Credential findings (an IAM key used from an unusual place): disable the key at once, then rotate it. ECS runtime findings: stop the task (ECS starts a clean one) and keep the finding for the post-mortem.
3. Treat it as SEV2 until shown harmless. Record it in the incident log (SOC 2 CC7.3).
