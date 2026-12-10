# PayOps360 infrastructure (AWS, Terraform)

```
infra/
  bootstrap/                 one-time, per AWS account: state bucket, GitHub OIDC, ECR, deploy roles
  modules/environment/       everything one environment needs (VPC, RDS, ECS, ALB, secrets, backups)
  environments/staging/      staging root module (calls modules/environment)
  environments/production/   production root module
```

Requirements: Terraform >= 1.11 (write-only attributes keep the database password out of
state), AWS provider 6.x, and credentials for the target account.

Order of first deployment, the secrets procedure and the backup and restore runbook are in
[docs/DEPLOYMENT.md](../docs/DEPLOYMENT.md).

Design choices:
- **Nothing secret in Terraform state.** The database password is generated as an ephemeral
  value and written to RDS and Secrets Manager through write-only attributes. Application
  keys (JWT, data encryption, Anthropic, SMTP) are created as empty secrets and filled by
  `scripts/aws/put-app-secrets.sh`.
- **Private by default.** Only the load balancer is public. ECS tasks and RDS sit in private
  subnets; the API is reachable only from the web console through ECS Service Connect.
- **Encrypted everywhere.** One customer-managed KMS key per environment for RDS, secrets,
  logs and backups; TLS 1.2+ at the load balancer; `rds.force_ssl` on the database.
- **CI owns the running image, Terraform owns everything else.** ECS services ignore task
  definition changes so a `terraform apply` never rolls back a release.
