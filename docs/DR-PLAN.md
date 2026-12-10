# Disaster recovery plan

## Objectives

| Item | Target |
|---|---|
| RPO (data loss) | 5 minutes: RDS point-in-time recovery |
| RTO (time to restore service) | 4 hours for a full region loss; 1 hour for a database restore in-region |
| Audit trail | No loss: anchors in S3 Object Lock prove the chain up to the last hourly anchor |

## What protects what

- **Database**: RDS PostgreSQL, Multi-AZ in production, 35-day automated backups with point-in-time recovery, plus AWS Backup daily copies to a second region (`infra/modules/environment`, `aws_backup_plan`).
- **Application**: stateless ECS tasks; images in ECR with immutable tags. Any image SHA can be redeployed.
- **Secrets**: AWS Secrets Manager. Replicate the app secret to the DR region before you need it.
- **Redis**: cache only. Losing it is safe: rate limits and SSE fall back to the database.
- **Audit anchors**: S3 Object Lock (compliance mode), cannot be deleted.

## Scenarios

### A. Bad data or bad migration (in-region)

1. Stop writes: scale the `backend` service to 0.
2. Restore the database to a point before the problem (`scripts/aws/dr-drill.sh <env> restore <ISO time>` prints and runs the commands).
3. Point the environment at the restored instance (`db_identifier_override` in Terraform, or swap the DNS CNAME) and redeploy the matching image SHA.
4. Run `GET /api/v1/audit/verify`. It must report `intact: true`.

### B. Availability-zone loss

Multi-AZ fails over automatically in 1 to 2 minutes. ECS reschedules tasks in the remaining zones. Check the dashboard; nothing else to do.

### C. Region loss (me-central-1)

1. Declare SEV1. Post on the status page.
2. In the DR region, restore the latest cross-region backup copy (AWS Backup console › Protected resources › Restore).
3. `terraform apply` the environment in the DR region with the restored database identifier and the same image SHA.
4. Move DNS to the DR load balancer. Re-register provider webhooks if the host name changed.
5. Expect data loss up to the last backup copy (up to 24 hours). Reconcile with providers' settlement files (Reconciliation module) to recover missing payments.

## Drills

Run a restore drill every quarter on staging, and once a year on a production snapshot:

```bash
scripts/aws/dr-drill.sh staging drill
```

The script restores the latest snapshot to a scratch instance, runs schema and row-count checks, prints the elapsed time (your measured RTO for the database step) and deletes the scratch instance. Keep its output as SOC 2 evidence (A1.3).
