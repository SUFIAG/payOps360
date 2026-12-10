# Deployment and operations runbook (AWS)

PayOps360 runs on AWS: ECS Fargate for the API and the web console, RDS PostgreSQL,
ElastiCache Redis, Secrets Manager, AWS Backup, an Application Load Balancer, and
CloudWatch and X-Ray for metrics and traces. Infrastructure is Terraform
in [`infra/`](../infra/README.md); releases go through GitHub Actions.

```
Internet ──HTTPS──► ALB ──► web console (Next.js, ECS) ──Service Connect──► API (Spring Boot, ECS) ──TLS──► RDS PostgreSQL
                                                                              │
                                                       Secrets Manager ◄──────┤ (keys injected at task start)
                                                     ElastiCache Redis ◄──TLS──┤ (rate limits, live-event fan-out)
                                         ADOT collector sidecar ──► CloudWatch metrics, X-Ray traces
```

For alarms and what to do when they fire, see [RUNBOOK.md](RUNBOOK.md). SLO targets are
in [SLO.md](SLO.md).

| Environment | Region | Shape |
|---|---|---|
| staging | me-central-1 | 2 AZs, 1 NAT, 1 task per service, single-AZ `db.t4g.medium`, 7-day PITR |
| production | me-central-1 | 3 AZs, NAT per AZ, 3 tasks per service, Multi-AZ `db.r7g.large`, 35-day PITR, daily + monthly backups copied to a DR region |

Region note: `me-central-1` keeps data in the GCC. If your PDPL assessment requires
in-kingdom hosting, change `region` (and the state bucket region) before the first apply.

---

## 1. First-time setup

Do this once per AWS account. Use an administrator role, from a workstation with
Terraform >= 1.11, AWS CLI v2, `jq` and `openssl`.

1. **Bootstrap** (state bucket, ECR, GitHub OIDC, deploy roles):
   ```bash
   cd infra/bootstrap
   terraform init
   terraform apply -var github_repository=<owner>/<repo>
   ```
   Then move the bootstrap state to S3: uncomment the `backend "s3"` block in
   `versions.tf`, fill in the bucket, and run `terraform init -migrate-state`.

2. **GitHub configuration** (repository settings):
   - Variables: `AWS_REGION` = `me-central-1`, `ECR_REGISTRY` = `<account>.dkr.ecr.me-central-1.amazonaws.com`.
   - Environments `staging` and `production`, each with the variable `AWS_DEPLOY_ROLE_ARN` from the bootstrap output `deploy_role_arns`.
   - On `production`: add required reviewers and allow only the `main` branch.
   - Branch protection on `main`: require the CI and CodeQL checks.
   - Turn on Dependabot alerts and security updates, and secret scanning.

3. **First images.** Push to `main`. The Deploy workflow builds and pushes both images
   tagged with the commit SHA. The staging deploy step fails the first time because the
   environment does not exist yet; that is expected.

4. **Certificate.** Request an ACM certificate for the console host name in the same region and validate it (DNS).

5. **Environment** (repeat for production):
   ```bash
   cd infra/environments/staging
   cp terraform.tfvars.example terraform.tfvars   # certificate ARN and the image SHA from step 3
   terraform init -backend-config="bucket=payops360-tfstate-<account-id>"
   terraform apply
   ```

6. **Application keys.** Generate and store them (never committed, never in Terraform state):
   ```bash
   ANTHROPIC_API_KEY=sk-ant-... scripts/aws/put-app-secrets.sh staging
   aws ecs update-service --cluster payops360-staging --service backend --force-new-deployment
   ```
   Tasks fail to start until this secret exists. ECS retries automatically.

7. **DNS.** Point the host name at the `alb_dns_name` output (alias record).

8. **First administrator.** The prod profile seeds nothing and self-signup is off. Create
   the first organisation and admin with a one-off task that enables sign-up, then disable
   it again. (A dedicated provisioning command is planned.)

## 2. Releases

- **Staging:** every push to `main` runs CI (unit, integration, E2E, scans). If it passes,
  the pipeline builds images tagged with the commit SHA and deploys them to staging.
- **Production:** run the *Deploy* workflow manually with the SHA that is on staging. The
  `production` environment waits for a reviewer. The same images are deployed; nothing is
  rebuilt.
- **Schema migrations** run in their own one-shot ECS task, `payops360-<env>-migrate` (same
  image, command `migrate`). It is the only task that gets the schema owner's credentials
  (`SPRING_FLYWAY_USER`, the RDS master user). It applies the Flyway migrations, then creates
  or updates the runtime login (`DB_USERNAME`, member of `payops_app`), and exits. Its logs
  are in the backend log group under the stream prefix `migrate`.
- **The API** has only the runtime login and starts with Flyway disabled. Before it serves
  traffic it checks the schema version (`payops_schema_version()`), and it refuses to start
  if the database is older than its code. A newer database is accepted, so a rollback still
  starts.
- **Order:** migration task, then the API, then the console. The *Deploy* workflow starts the
  API rollout only when the migration task exits with 0. Old API tasks keep running against
  the migrated schema during the rollout, so **every migration must be backward
  compatible** (expand, deploy, then contract in a later release).
- **Rollback:** ECS rolls back by itself when new tasks never become healthy (deployment
  circuit breaker). To go back to an earlier release on purpose, run *Deploy* for production
  with the earlier SHA. Database migrations are not rolled back; fix forward.

## 3. Secrets

| Secret | Holds | How it changes |
|---|---|---|
| `payops360-<env>/database` | Schema owner (`username`, `password`) and runtime login (`app_username`, `app_password`) | Terraform (`db_password_version`) |
| `payops360-<env>/app` | `JWT_SECRET`, `DATA_ENCRYPTION_KEY`, `AUDIT_HMAC_KEYS`, `ANTHROPIC_API_KEY`, SMTP credentials | `scripts/aws/put-app-secrets.sh` |

All secrets are encrypted with the environment's KMS key. ECS reads them at task start;
only the task execution role can read them. Restart the backend after any change.

- **Rotate the JWT key:** `ROTATE_JWT=1 scripts/aws/put-app-secrets.sh <env>`, then force a
  new backend deployment. Everyone has to sign in again; no data is lost.
- **Rotate the database password:** increase `db_password_version` by one in the module call,
  `terraform apply`, then force a new backend deployment at once. Existing connections stay
  open; new connections need the new password.
- **Rotate the audit HMAC key:** `ROTATE_AUDIT_KEY=1 scripts/aws/put-app-secrets.sh <env>`,
  then force a new backend deployment. The new key seals new entries; the old keys stay in
  the list to verify older ones. Never drop an old key.
- **Data encryption key:** never replace it in place. It protects stored MFA and webhook
  secrets. Key rotation with re-encryption (KMS-backed envelope keys) is planned.

## 3a. Upgrading an existing environment to this release

This release adds Redis, observability, a runtime database login, a separate migration
task, external audit anchors and migrations V6 to V10. Do it once per environment, staging
first:

0. Apply `infra/bootstrap` once. The deploy roles gain `ecs:RunTask` and `ecs:DescribeTasks`
   in their own cluster, which the migration step needs.
1. Add the audit key to the app secret: `scripts/aws/put-app-secrets.sh <env>` (it keeps
   existing values and generates `AUDIT_HMAC_KEYS` if it is missing). The API refuses to
   start without it.
2. Increase `db_password_version` by one in the module call. This regenerates the database
   secret with the new `app_username` and `app_password` fields. Without this step the
   task definition refers to fields that do not exist and tasks fail to start. (It also
   rotates the master password; that is expected.)
3. `terraform apply`. This creates the ElastiCache replication group (5 to 10 minutes),
   the alarms, the dashboard, the collector sidecar, the migrate task definition and the
   audit anchor bucket. The running services keep their task definitions until the next
   deploy.
4. Deploy the release with the *Deploy* workflow. Its migration task runs V6 to V10:
   - V8 rebuilds `payment_events`, `provider_health_snapshots`, `login_attempts` and
     `ai_interactions` as partitioned tables and copies their rows. It holds an exclusive
     lock on those tables while it runs. Time it on a restored copy of production first;
     on large tables, plan a maintenance window.
   - V9 enables row-level security and creates the `payops_app` role.
5. Check: `GET /api/v1/audit/verify` returns `intact: true`, the dashboard shows data, and
   the `redis-fallback` alarm stays OK. After the next full hour, `verify` also reports
   `anchor: VERIFIED`, and the anchor bucket contains `anchors/org-<id>/` objects.

V8 and V9 are not backward compatible with the Phase 1 release (the old API connects as
the owner and expects unpartitioned tables), so do not roll back past this release. Fix
forward, or restore the database (section 4).

**Audit anchor bucket:** anchors are locked in S3 Object Lock *compliance* mode for
`audit_anchor_retention_days` (7 years by default, 14 days on staging). Nobody can delete
them before then, the account root included. The bucket cannot be destroyed while it
holds locked objects. Do not raise the retention by mistake: it cannot be shortened for
objects already written.

## 3b. Upgrading to the Phase 3 release (GCC readiness)

No infrastructure change: no new AWS resource, secret or Terraform variable.

1. Deploy with the *Deploy* workflow. Its migration task runs V11: new columns on
   `organizations` and `users`, and the `billing_plans`, `billing_subscriptions` and
   `billing_statements` tables. V11 only adds columns with defaults and new tables, so it
   takes no long lock, and the previous API release keeps working against it (rollback is safe).
2. Every organisation that existed before V11 is put on the **Growth** plan. Review this
   list with the commercial team and change plans where needed (Plan & Billing page, as an
   administrator of that tenant).
3. Optional: `PAYOPS_BILLING_DEFAULT_PLAN` (default `STARTER`) sets the plan of new self-service
   sign-ups.
4. Check: sign in, switch to Arabic (header button), and confirm the console renders right
   to left; open *Plan & Billing* and confirm the estimate shows SAR and 15 % VAT.

Behaviour to communicate to customers: inviting users beyond the plan's seat limit now fails
with HTTP 402 `PLAN_LIMIT_EXCEEDED`, and AI features fall back to the rules engine when the
monthly token allowance is used up.

## 3c. Upgrading to the Phase 4 release (connectors, screening, SSO)

1. Run `terraform apply`. The only change is the API environment variable `SSO_PUBLIC_BASE_URL`.
2. Deploy. The migration task runs V12–V15. They add tables and one nullable column
   (`payments.screening_status`), so rollback to the Phase 3 API is safe.
3. Load the sanctions lists once (console: *Sanctions Screening → Lists → Refresh now*, or
   `POST /api/v1/screening/lists/refresh`). Until then, only high-risk countries are screened.
4. Provider webhooks reach the API through the console host:
   `https://<domain>/api/v1/webhooks/{stripe|checkout}/{endpointId}`.
   SCIM uses `https://<domain>/scim/v2`. Both are proxied by the frontend, like the rest of `/api/v1`.
5. Outbound HTTPS (already allowed on port 443) now also goes to these hosts:
   - payment providers: api.stripe.com, api(.sandbox).checkout.com
   - customers' identity providers
   - ECB rates: www.ecb.europa.eu
   - sanctions lists: www.treasury.gov and scsanctions.un.org

Settings, with their defaults:

| Variable | Default | What it does |
|---|---|---|
| `PAYOPS_FX_REFRESH_ENABLED` | `true` | Turns the ECB rate refresh on or off |
| `PAYOPS_FX_PROVIDER` | `ECB` | Rate source; `BUILT_IN` uses only the built-in table and fetches nothing |
| `PAYOPS_SCREENING_REFRESH_ENABLED` | `true` | Turns the daily sanctions list refresh on or off |
| `SSO_PUBLIC_BASE_URL` | set by Terraform | Console origin for the OIDC redirect |

Provider API keys, webhook secrets, OIDC client secrets and SCIM tokens are entered in the
console. They are AES-GCM encrypted in the database (SCIM tokens are stored as hashes), not
kept in Secrets Manager.

## 4. Backups and restore

What is protected:
- **RDS automated backups:** point-in-time recovery to any second in the retention window
  (7 days on staging, 35 days on production).
- **AWS Backup:** daily recovery points (14 days on staging, 35 on production) and monthly
  ones (90 days on staging, 7 years on production, moved to cold storage after 30 days). On
  production every recovery point is also copied to the DR region.
- **Final snapshot** when the database is deleted. Production also has deletion protection.
- Failed backup or copy jobs notify the `payops360-<env>-ops` SNS topic (`alarm_email`).

Targets: RPO 5 minutes (point-in-time recovery), RTO 2 hours for a database restore.

**Restore to a point in time** (bad migration, accidental deletion):
1. Stop writes: scale the backend to 0 (`aws ecs update-service --cluster payops360-<env> --service backend --desired-count 0`).
2. Restore into a new instance:
   ```bash
   aws rds restore-db-instance-to-point-in-time \
     --source-db-instance-identifier payops360-<env> \
     --target-db-instance-identifier payops360-<env>-restore \
     --restore-time 2026-12-07T09:15:00Z \
     --db-subnet-group-name payops360-<env> \
     --vpc-security-group-ids <db security group id> \
     --db-parameter-group-name payops360-<env>-pg16
   ```
3. Check the data on the restored instance.
4. Swap: rename the old instance (`payops360-<env>-old`), then rename the restored one to
   `payops360-<env>`. The endpoint stays the same, so the task definition does not change.
5. Scale the backend back up and run `terraform plan` to confirm there is no drift.
6. Check the audit chain: `GET /api/v1/audit/verify` must return `intact: true`.

**Restore from AWS Backup** (older than the PITR window, or in the DR region): AWS Backup
console, choose the vault and recovery point, then *Restore*. Continue from step 3.

**Drill:** restore staging from a production recovery point once a quarter. Record the
time taken against the RTO.

## 5. Day-to-day

- Logs: CloudWatch log groups `/payops360/<env>/backend` and `/frontend` (90 days, KMS-encrypted). Every request carries an `X-Correlation-Id`.
- Health: ECS container health checks call `/actuator/health/liveness`. The ALB checks the console at `/login`. `/actuator` is never reachable from the internet.
- Shell access to containers is disabled (`enable_execute_command = false`). Use logs and the read-only console.
- Client IPs: the API trusts `X-Forwarded-For` only from inside the VPC (`TRUSTED_PROXIES`), so rate limits and lockout key on the real client address.
- Metrics and traces: the ADOT collector sidecar scrapes `/actuator/prometheus` over
  loopback and sends selected metrics to CloudWatch (namespace `PayOps360`) and traces to
  X-Ray. Log lines carry the trace id.
- Audit anchors: at minute 5 of every hour, one task copies the head of each tenant's audit
  chain to the `payops360-<env>-audit-anchors-<account>` bucket. The `audit-anchor-failed`
  alarm fires if it cannot write.
- Data retention: a nightly job (02:30 UTC) drops expired monthly partitions and deletes
  old operational rows (365 days), security logs (90 days) and housekeeping rows (30 days).
  Audit logs are never deleted.
