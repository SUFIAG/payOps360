# SOC 2 Type I evidence pack

A Type I report tests that controls are **designed and in place on one date**. This file maps each Trust Services criterion in scope (Security, Availability, Confidentiality) to the PayOps360 control and to the evidence the auditor gets. Readiness narrative: `docs/COMPLIANCE.md` §4.

## How to produce the pack

1. Sign in as an administrator of the platform operator organisation.
2. **Operations & Status › Export SOC 2 evidence**. The ZIP contains:
   - `users-and-roles.csv`, `access-review.csv`: every user, role, MFA state, last sign-in and review flags (inactive 90 days, privileged without MFA)
   - `permission-matrix.csv`: role × permission
   - `audit-log.csv` and `audit-chain-verification.json`: audited changes and the integrity check with the last anchor
   - `sso-scim-settings.json`, `config-snapshot.json`, `README.txt`
   - `manifest.json` with the SHA-256 of each file. The export itself is written to the audit trail.
3. Add the items below that live outside the application.

## Control map

| Criterion | Control | Evidence |
|---|---|---|
| CC1.4, CC1.5 | Security responsibilities, on-call rota | `docs/ONCALL.md`, signed policies (HR) |
| CC2.2 | Security policy communicated | `SECURITY.md`, onboarding record |
| CC3.2 | Risk assessment | `docs/PayOps360-Enterprise-Review.html`, threat model in `SECURITY.md` |
| CC5.2 | Change management: PR review, CI, protected `main`, manual production approval | GitHub branch protection screenshot, `.github/workflows/*`, Deploy run history |
| CC6.1 | Role-based access, least privilege | `permission-matrix.csv`; row-level security (migration V9) |
| CC6.1 | MFA (TOTP), enforced for privileged roles; SSO (OIDC/SAML) and SCIM | `access-review.csv` (MFA column), SSO settings screenshot |
| CC6.2, CC6.3 | Joiner/mover/leaver; quarterly access review | `access-review.csv` signed by the reviewer |
| CC6.6 | Rate limiting, WAF/ALB, TLS only | `SecurityConfig`, ALB listener config, Terraform |
| CC6.7 | Encryption in transit (TLS 1.2+) and at rest (RDS, S3, Secrets Manager KMS); provider keys encrypted in the DB | Terraform `storage_encrypted`, KMS key policy |
| CC7.1 | Vulnerability scanning: Dependabot, CodeQL workflow (`codeql.yml`) | GitHub security tab export |
| CC7.2 | Monitoring and alerting: CloudWatch alarms, SLO burn-rate alerts | `docs/SLO.md`, alarm list |
| CC7.3 | Tamper-evident audit trail with HMAC chain and S3 Object Lock anchors | `audit-chain-verification.json` |
| CC7.4, CC7.5 | Incident response and post-mortems | `docs/ONCALL.md`, `docs/RUNBOOK.md`, post-mortems |
| CC8.1 | Schema changes through versioned migrations run by a separate task | `backend/src/main/resources/db/migration`, Deploy logs |
| CC9.2 | Vendor management: AWS, payment providers, Anthropic | Vendor list with SOC reports (procurement) |
| A1.2 | Multi-AZ database, ECS across AZs, backups, cross-region copy | Terraform, AWS Backup report |
| A1.3 | Restore tested | `scripts/aws/dr-drill.sh` output, `docs/DR-PLAN.md` |
| C1.1 | Confidential data identified; data retention job | `docs/COMPLIANCE.md` §1, retention job logs |
| C1.2 | Disposal at end of retention | Retention job audit entries |

## Before the audit date

- [ ] Run the access review and fix every flagged account.
- [ ] Run a DR drill and keep the output.
- [ ] Export the evidence ZIP on the audit date and hand it over unchanged (the manifest hashes prove it).
- [ ] Close or risk-accept every high finding from the pen test (`docs/PENTEST-PREP.md`).
