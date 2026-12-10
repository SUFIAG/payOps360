# PayOps360 — Compliance mapping (PDPL, SAMA CSF, SOC 2) and pen test scope

Roadmap Phase 4. This document maps regulatory and audit requirements to what the code and the AWS setup do today, and lists the gaps. It is an engineering input for your legal counsel, DPO and auditor. It is not legal advice and not a certification.

Status keys: **Met** (built and tested), **Partial** (built, but a process or evidence is missing), **Gap** (not built).

## 1. Scope and data inventory

| Data | Where | Personal data? | Protection |
|---|---|---|---|
| User accounts (name, email, role, MFA secret, password hash) | `users`, `user_sessions` | Yes | BCrypt hash, MFA secret encrypted (AES-GCM), RLS by organization |
| Payment records (amount, currency, provider, status, card last 4, country, customer reference) | `payments` (partitioned) | Indirect (customer reference, last 4) | No full card number (PCI scope stays small), RLS, retention purge |
| Counterparty name for sanctions screening | `screening_hits` only, and only when there is a hit | Yes | Not stored on payments (data minimisation); reviewer access only (`SCREENING_REVIEW`) |
| Provider webhooks | `inbound_webhook_events` | No | Raw payload is never stored; only event type and SHA-256 hash |
| Provider API keys, webhook secrets, OIDC client secrets | `provider_connections`, `sso_configurations` | No (secrets) | AES-GCM encrypted at rest, write-only in the API |
| SCIM tokens | `scim_tokens` | No (secret) | Only the SHA-256 hash is stored |
| Audit trail | `audit_logs` + S3 Object Lock anchors | Yes (actor email, IP) | Append-only (DB triggers + HMAC chain), anchored to WORM storage |
| AI prompts and answers | `ai_interactions` | Possibly | Org can disable AI; usage metered and capped |

Hosting: AWS `me-central-1` (UAE). If your PDPL assessment requires in-kingdom hosting, change the region before the first deploy (`docs/DEPLOYMENT.md`).

## 2. Saudi PDPL (Personal Data Protection Law) and its Implementing Regulations

| Requirement | Status | How PayOps360 meets it / what is missing |
|---|---|---|
| Lawful basis and purpose limitation | Partial | Data is processed only to run payment operations for the customer (controller). You must document the lawful basis in the customer contract (DPA) — **process** |
| Data minimisation | Met | Card last 4 only; counterparty names kept only for sanctions hits; webhook payloads not stored |
| Retention limits | Met | Configurable retention purge job (Phase 2); time-series tables partitioned by month and dropped |
| Data subject rights (access, correction, erasure) | Partial | Users can edit profile; admins can disable users and SCIM deprovisions. **Gap:** no self-service export or hard-erase endpoint for a user; audit rows are kept by design (legal obligation) — document this exception |
| Security of processing | Met | TLS, encryption at rest (RDS/KMS, AES-GCM fields), RLS tenant isolation, MFA, SSO, rate limits, audit trail |
| Breach notification (72 hours to SDAIA) | Partial | Alarms and runbook exist (`docs/RUNBOOK.md`). **Process:** write the breach-notification procedure and a register |
| Cross-border transfer | Partial | Data stays in `me-central-1`; outbound calls go to Stripe, Checkout.com, ECB (no personal data), OFAC/UN (no personal data), Anthropic (AI, optional). **Process:** transfer assessment for Stripe/Checkout.com/Anthropic, or disable AI for KSA tenants |
| Processor obligations (you are the processor for your customers) | Gap — process | Publish a DPA template and sub-processor list (AWS, Stripe, Checkout.com, Anthropic) |
| Records of processing activities | Gap — process | Use section 1 of this file as the starting register |
| DPO appointment | Gap — process | Required for large-scale or sensitive processing; decide with counsel |

## 3. SAMA Cyber Security Framework (CSF) — application controls

SAMA CSF applies to your customers (banks, finance companies, payment firms). They will ask you, as a third party, to show these controls.

| CSF domain / control | Status | Evidence in PayOps360 |
|---|---|---|
| 3.1 Leadership and governance | Gap — process | Security policy, roles, and a named security owner |
| 3.2 Risk management | Partial | `docs/PayOps360-Enterprise-Review.html` risk register; needs yearly risk assessment |
| 3.3.5 Identity and access management | Met | RBAC with 22 permissions, maker-checker on refunds (`REFUND_APPROVE`, four-eyes enforced), MFA, OIDC SSO with enforcement, SCIM deprovisioning, session revocation |
| 3.3.6 Application security | Met | OWASP controls, input validation, CSP/HSTS headers, idempotency keys, signed inbound webhooks (Stripe-Signature, Cko-Signature), SSRF guard on outbound webhooks |
| 3.3.7 Change management | Met | GitHub Actions CI, required tests, migrations in a separate task, staging before production |
| 3.3.8 Infrastructure security | Met | Private subnets, security groups, WAF-ready ALB, no public DB |
| 3.3.9 Cryptography | Partial | TLS 1.2+, KMS, AES-GCM, HMAC. **Gap:** key rotation with re-encryption (planned) |
| 3.3.11 Data protection | Met | RLS tenant isolation, field encryption, retention purge |
| 3.3.14 Security event management | Partial | Audit trail + CloudWatch alarms. **Gap:** SIEM forwarding and 24/7 monitoring |
| 3.3.15 Incident management | Partial | Incident module and runbook. **Process:** customer notification SLA |
| 3.3.16 Threat management / vulnerability management | Partial | Dependency scanning in CI. **Gap:** yearly external pen test (section 5) |
| 3.4 Third-party security | Gap — process | Due diligence on AWS, Stripe, Checkout.com, Anthropic; keep their SOC 2 / PCI reports |
| Business continuity (SAMA BCM) | Partial | Multi-AZ RDS, PITR, cross-region backup copies, restore steps in `docs/DEPLOYMENT.md` §4. **Process:** yearly restore drill with evidence |

Related SAMA rules your customers will raise: the Counter-Fraud Framework (PayOps360 provides risk scoring and alerts, not fraud case management) and AML/CFT rules (PayOps360 provides a sanctions screening hook on OFAC SDN and UN lists; it is not a full AML monitoring system).

## 4. SOC 2 Type I readiness (Security, Availability, Confidentiality)

Type I tests that controls are **designed** correctly at one date. Type II (6–12 months later) tests that they **operated**.

| Trust criterion | Ready? | Evidence to collect |
|---|---|---|
| CC1 Control environment | No | Code of conduct, org chart, security owner, background checks |
| CC2 Communication | Partial | `docs/SECURITY.md`, customer-facing security page |
| CC3 Risk assessment | Partial | Enterprise review; formal yearly risk assessment |
| CC5/CC6 Logical access | Yes | RBAC, MFA, SSO/SCIM, access reviews (export users + roles quarterly) |
| CC6.1 Encryption | Yes | KMS, TLS, AES-GCM fields |
| CC7 System operations | Partial | Alarms, OpenTelemetry, incident runbook; on-call rota needed |
| CC8 Change management | Yes | CI, code review, migration task, release notes |
| CC9 Vendor risk | No | Vendor register with SOC 2 reports |
| A1 Availability | Partial | `docs/SLO.md`, Multi-AZ, backups; restore drill evidence |
| C1 Confidentiality | Yes | Tenant RLS, retention purge, secrets write-only |

Readiness steps: pick a compliance tool or spreadsheet; write about 15 policies (access, change, incident, vendor, BCP, data retention, encryption, acceptable use, HR security, risk); collect the evidence above; run a readiness review with the audit firm; then book the Type I audit.

## 5. External penetration test — scope for the vendor

- **Targets:** console (Next.js), REST API `/api/v1/**`, SCIM `/scim/v2/**`, webhook receivers `/api/v1/webhooks/**`, staging environment only.
- **Test accounts:** two organizations, one user per role (ADMIN, OPERATIONS_MANAGER, ANALYST, SUPPORT, AUDITOR), one SSO-enforced org with a test IdP.
- **Focus areas:** tenant isolation (IDOR across organizations, RLS), authorization per permission, maker-checker bypass on refunds, JWT/refresh-token handling, OIDC flow (state, nonce, PKCE, redirect URI), SCIM token abuse, webhook signature bypass and replay, SSRF via notification webhooks, rate limits, CSV/XML export injection, AI prompt injection through payment fields.
- **Out of scope:** AWS infrastructure denial of service, third-party systems (Stripe, Checkout.com, IdPs).
- **Deliverables:** report with CVSS scores, a retest after fixes, and an attestation letter for customers.
- **Rules:** a named contact, a test window, and IP allow-listing on the WAF during the test.
