# PayOps360 — Security Architecture

The controls below map to **OWASP ASVS 4.0 (L2)**, the **OWASP API Security Top 10** and **PCI DSS v4.0** requirements 3, 7, 8 and 10. Requirement 3 is satisfied by design: no card PAN, CVV or track data is ever accepted; card payments carry only the last 4 digits.

## Authentication

| Control | Implementation |
|---|---|
| Password storage | BCrypt cost 12. Passwords over 72 bytes are rejected, never silently truncated. |
| Password policy (NIST 800-63B, PCI 8.3.6) | Minimum 12 characters; upper, lower, digit and symbol; deny-list of common passwords; no email or name fragments; no 4+ repeated characters; history of last 5; 90-day expiry forces a change |
| Account provisioning | No public sign-up. Admins create users with a random 16-character temporary password. The API refuses all calls until the user changes it (`PASSWORD_CHANGE_REQUIRED`). |
| MFA | RFC 6238 TOTP (any authenticator app), ±1 step drift, **replay protection** (each 30 s step is usable once), 10 single-use recovery codes stored as SHA-256 hashes. TOTP seeds are encrypted at rest with **AES-256-GCM**. Organisations can make MFA mandatory; users are then forced to enrol at first sign-in. |
| Brute force | Progressive account lockout: 5 failures lock for 15 min, doubling per block up to 24 h. MFA failures count too. Per-IP ceiling of 30 failures per 15 min. Sliding-window rate limit of 10 auth requests per minute per IP. |
| Enumeration | Unknown user, wrong password, locked and disabled accounts all return the same message, with equalised BCrypt timing. |
| Login forensics | Every attempt is recorded (email, IP, user agent, outcome, reason). |

## Sessions and tokens

| Control | Implementation |
|---|---|
| Access token | HS512 JWT, **15 min** lifetime. `typ` claim prevents token confusion (an MFA-challenge token is never accepted as an access token). Bound to a server-side session id (`sid`) that is checked on every request (10 s cache), so revocation is near-immediate. |
| Refresh token | 256-bit opaque random value. Only its SHA-256 hash is stored. Delivered **only** in an `HttpOnly; Secure; SameSite=Strict` cookie scoped to `/api/v1/auth`. Never readable by JavaScript and never in a response body. |
| Rotation and theft detection | Every refresh rotates the token. Presenting an already-rotated token revokes the **whole session family** and raises a `TOKEN_REUSE_DETECTED` audit event. A 10 s grace window absorbs benign multi-tab races. |
| Absolute lifetime | 12 h per session family; rotation never extends it. |
| CSRF | Cookie-authenticated endpoints (`/auth/refresh`, `/auth/logout`) require `X-Requested-With: payops`. Browsers cannot set this cross-site without a CORS pre-flight, and CORS is restricted to an allow-list. All other endpoints use Bearer tokens. |
| Revocation | Logout, password change (other devices), role change, disable, password or MFA reset all revoke sessions. Users can list and revoke their own sessions. |
| Front end | Access token kept **in memory only** (no localStorage). The session is restored from the HttpOnly cookie through a same-origin proxy. |

## Authorisation

- Five least-privilege roles mapped to 12 fine-grained permissions. Every endpoint uses `@PreAuthorize(hasAuthority(...))` on permissions, never on role names.
- Segregation of duties: only `ADMIN` manages users; `AUDITOR` is read-only plus the audit trail; admins cannot change their own role or status.
- **Tenant isolation:** every query is scoped by `organization_id` taken from the token, never from user input. The live event stream is partitioned per tenant.
- **Row-level security (defence in depth):** PostgreSQL RLS policies (`tenant_isolation`, migration V9) cover the 19 tenant tables. Each connection carries the caller's organisation in the `payops.org_id` setting. Background jobs that work across tenants set `payops.bypass_rls`. A connection with neither sees no tenant rows. A missing `WHERE organization_id = ?` therefore returns nothing instead of another tenant's data.
- **Least-privilege database role:** the API connects as a login in the `payops_app` role. That role owns nothing, so it cannot run DDL, disable triggers or bypass RLS. It has no `UPDATE`, `DELETE` or `TRUNCATE` on `audit_logs` and no access to the Flyway history. In AWS, migrations run in a separate one-shot task, the only one that holds the schema owner's credentials (`SPRING_FLYWAY_USER`). The API task never receives them; it starts with Flyway disabled and refuses to start against a schema older than its code. The runtime login sees the schema version only through `payops_schema_version()`. Partition upkeep goes through two `SECURITY DEFINER` functions that accept only the four partitioned tables.

## API and transport hardening

- Security headers on both API and web tier:
  - HSTS
  - CSP: `default-src 'none'` on the API. On the web tier, a per-request nonce with `'strict-dynamic'` (no `'unsafe-inline'` or `'unsafe-eval'` for scripts), set by `frontend/proxy.ts`
  - X-Frame-Options DENY
  - nosniff
  - Referrer-Policy no-referrer
  - Permissions-Policy
  - COOP
  - Cache-Control no-store
- Bean Validation on every request DTO, with size limits on every string. Search inputs are escaped. SQL is fully parameterised.
- Errors return a stable code plus a correlation id. Stack traces and exception messages never leave the server.
- Idempotency keys on payment ingestion prevent duplicate payments on client retries.
- Optimistic locking (`@Version`) on aggregates prevents lost updates.
- Actuator: only health and info are public. Metrics require `USER_MANAGE`. Swagger is enabled in the dev profile only.
- Secrets come from the environment. Startup **fails** if `JWT_SECRET`, `DATA_ENCRYPTION_KEY` or `AUDIT_HMAC_KEYS` is missing, or if a dev key is used outside the dev profile.
- Startup **fails** if no Spring profile is set explicitly, or if `dev` and `prod` are both active. The fallback default is `prod`, never `dev`.
- Client IPs: `X-Forwarded-For` is honoured only from trusted proxies (`TRUSTED_PROXIES`, default loopback). Rate limits and login lockout cannot be bypassed with a forged header.
- Payment ingest idempotency: the same `Idempotency-Key` with a different request returns 422 `IDEMPOTENCY_KEY_REUSED`; a concurrent duplicate returns 409 `IDEMPOTENCY_IN_PROGRESS`.
- Creating or inviting a user with an email already in use returns a generic `EMAIL_UNAVAILABLE`, which does not say which tenant holds it.
- **Cross-tenant email enumeration (decision: accept and detect).** Email addresses are unique across tenants, so an administrator can learn that an address is registered *somewhere*. This is accepted. It is limited and watched: each tenant gets 10 collisions per rolling 24 hours; after that every invite and create in that tenant returns 429. Every collision is audited (`EMAIL_UNAVAILABLE`, address masked), and the `email-enumeration` alarm fires above 20 per hour.
- **Rate limits** are shared across API tasks through Redis (ElastiCache, TLS, sliding window in a Lua script): 10 auth requests per minute per IP, recovery endpoints per IP, and an API budget per user. The live event stream is limited to 5 connections per user and 500 per tenant, and re-checks the session every minute. If Redis is unreachable, limits fall back to per-task budgets and the `redis-fallback` alarm fires.
- **Outbound webhooks (SSRF):** notification channels can only reach public addresses. The HTTP client resolves the host itself and refuses private, loopback, link-local (including the cloud metadata address 169.254.169.254), CGNAT, multicast and reserved ranges, for IPv4 and IPv6, including IPv4 addresses embedded in IPv6 forms (mapped, NAT64, 6to4). The vetted address is the one connected to, so DNS rebinding cannot swap it. Redirects are not followed, system proxies are ignored and URLs with credentials are refused.

## Audit trail (PCI DSS 10)

- An append-only `audit_logs` table records:
  - login success, failure and block; lockouts; MFA events; token reuse;
  - password and role changes; user lifecycle;
  - payment status changes; provider changes; alert and incident actions;
  - AI investigations and copilot queries.
- **Tamper evidence:** each entry stores `HMAC-SHA256(key, previousSeal | content)` plus the key id. The key (`AUDIT_HMAC_KEYS`) lives in AWS Secrets Manager, encrypted with the environment KMS key, never in the database, so DB access alone cannot forge or rewrite the chain. Rows written before migration V6 keep a plain SHA-256 hash; an unkeyed row after a keyed one fails verification (no downgrade). Appends are serialised per tenant with a PostgreSQL advisory lock. `GET /api/v1/audit/verify` re-computes the chain from the first row (which must have no predecessor) and reports the first broken entry.
- **Append-only in the database:** triggers refuse `UPDATE`, `DELETE` and `TRUNCATE` on `audit_logs` and any `INSERT` that is not HMAC-sealed. The application connects with a role that does not own the table, so it cannot disable the triggers.
- **External anchors:** every hour the head of each tenant chain (entry id and seal) is written to an S3 bucket with Object Lock in compliance mode. For the retention period (7 years in production), no one can delete or overwrite an anchor, the account root included. Because each seal covers the seal before it, an anchor fixes the whole chain up to that entry. `GET /api/v1/audit/verify` compares the chain with the newest anchor and reports `anchor: VERIFIED`, `MISMATCH`, `NOT_REACHED`, `NONE_YET`, `UNAVAILABLE` or `NOT_CONFIGURED`. A chain that someone rewrote, even with database owner access *and* the HMAC key, or truncated after an anchor, fails verification. The API's task role can add and read anchors, but cannot delete them or change their lock. Limit: someone holding that task role's credentials could add a forged newer anchor next to the genuine ones, which stay in place. Check the bucket's object list during an investigation (see [RUNBOOK.md](RUNBOOK.md)).
- **Key rotation:** `ROTATE_AUDIT_KEY=1 scripts/aws/put-app-secrets.sh <env>` puts a new key first and keeps the old ones for verification. Never remove an old key while rows sealed with it exist.
- **Retention:** the nightly retention job never deletes audit rows.
- Audit writes run in their own transaction, so a rejected operation still leaves its trace.

## AI security and governance

- Generative AI is opt-in per tenant (`organizations.ai_enabled`) and runs only when an API key is configured.
- Copilot tools are **read-only** and tenant-scoped. Customer references are masked (`***1234`) before data leaves the platform. Card data never exists in the system.
- Prompt-injection guardrails:
  - Data is wrapped in `<data>` tags and declared untrusted.
  - Instructions inside data are ignored.
  - LLM structured outputs are re-validated against allow-lists before use (for example, smart-search filters).
- Every LLM call is recorded in `ai_interactions` (feature, engine, tokens, latency, success) and copilot queries are audited.
- Failure isolation: any LLM error falls back to the deterministic engine; AI never blocks payment ingestion.

## Production checklist

1. Set `JWT_SECRET` (≥ 512-bit random, base64), `DATA_ENCRYPTION_KEY` (256-bit, base64; ideally from a KMS or HSM), `DB_PASSWORD`, `ALLOWED_ORIGINS`.
2. Run with `SPRING_PROFILES_ACTIVE=prod` (no dev seeding or simulator, no Swagger). Set `TRUSTED_PROXIES` to your load balancer's address range (Java regex).
3. Set `organizations.mfa_required = true` for every tenant (the default for new tenants).
4. Terminate TLS 1.2+ at the edge. Forward `X-Forwarded-*` only from trusted proxies.
5. Run multiple replicas behind a WAF, with `REDIS_ENABLED=true` so rate limits and the live stream are shared across replicas.
6. Run the API as the least-privilege runtime login (`DB_USERNAME`) with `SPRING_FLYWAY_ENABLED=false`, and run migrations in the separate migration task as the schema owner (`SPRING_FLYWAY_USER`). Set `AUDIT_ANCHOR_BUCKET` to the Object Lock bucket. The API warns at startup if the runtime role is a superuser or has `BYPASSRLS`.
7. Ship logs (with correlation ids) to the SIEM. Alert on `TOKEN_REUSE_DETECTED`, `ACCOUNT_LOCKED`, `LOGIN_BLOCKED` and `EMAIL_UNAVAILABLE` (CloudWatch alarms exist for token reuse and enumeration; see [RUNBOOK.md](RUNBOOK.md)).
