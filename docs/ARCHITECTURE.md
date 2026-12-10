# PayOps360 — Architecture

## System context

```
 Operators (browser) ──HTTPS──► Next.js 16 web tier ──/api/v1 proxy──► Spring Boot 4.2 API ──► PostgreSQL
                                  (CSP, same-origin cookies)             │  ├─ SSE live stream
 Provider webhooks / merchant systems ──────────────────────────────────►│  ├─ Scheduled jobs (ShedLock)
                                                                          │  └─ Claude API (optional, Gen-AI)
```

## Backend: hexagonal modular monolith

Each business module follows **ports and adapters**:

```
com.payops.<module>
├── domain/                 pure Java: aggregates, value objects, domain services (no Spring/JPA/Jackson)
├── application/
│   ├── port/input/         use-case interfaces + view models (driving ports)
│   ├── port/output/        repository / gateway interfaces (driven ports)
│   └── service/            use-case implementations (transactions, orchestration)
└── adapter/
    ├── input/web|scheduler REST controllers, scheduled jobs (driving adapters)
    └── output/persistence  JPA/JDBC, Claude, cross-module bridges (driven adapters)
```

| Module | Responsibility |
|---|---|
| `identity` | Users, organisations, authentication, MFA, sessions, RBAC, Spring Security wiring |
| `audit` | Tamper-evident audit trail, integrity verification |
| `payment` | Payment aggregate and state machine, ingestion (idempotent), search, stuck detection |
| `provider` | Provider catalogue, SLA, health snapshots |
| `alert` | Alert lifecycle, de-duplication, auto-resolve |
| `incident` | Incident lifecycle, alert correlation, impact, AI analysis attachment |
| `analytics` | CQRS read model: KPIs, time series, breakdowns (JDBC, SQL aggregates) |
| `intelligence` | AI: risk engine, anomaly detection, forecasting, routing, copilot, RCA, smart search, briefing |
| `billing` | Plan catalogue, subscription history, usage metering (read from the owning modules), plan limits, monthly statements, payment-gateway port |
| `shared` | Kernel: domain primitives, API envelope, error handling, correlation ids, SSE fan-out, platform config |
| `bootstrap` | Dev-only demo tenant seeder and traffic simulator |

**Rules enforced by ArchUnit (`HexagonalArchitectureTest`):**
- The domain is framework-free.
- `application` never depends on adapters or on web or persistence frameworks.
- Modules talk to each other only through ports, never through another module's adapters or services.
- The shared kernel does not depend on business modules.
- Domain packages are acyclic.

### Cross-module collaboration (all through ports)

```
payment ──RiskScoringPort──► intelligence (RiskScoringAdapter → RiskEngine)
payment ──ProviderDirectory──► provider (ProviderCatalogUseCase)
payment ──PaymentSignalPort──► alert (RaiseAlertUseCase)           [high-risk, stuck]
alert ──AlertContextPort──► incident (IncidentCorrelationUseCase)  [auto-correlation]
intelligence ──AlertingPort──► alert                               [AI anomalies]
intelligence ──OperationsDataPort──► analytics/provider/incident/alert/payment use cases
identity ──SeatAllowance──► billing (PlanLimitUseCase)           [invite, create, re-enable]
intelligence ──AiAllowancePort──► billing (PlanLimitUseCase)     [monthly AI token allowance]
billing ──UsageSource──► payment / intelligence / identity use cases [payments, AI tokens, seats]
billing ──TenantDirectory──► identity (OrganizationDirectoryUseCase) [time zone, active tenants]
* ──AuditTrail──► audit
```

`PlanLimitUseCase` takes the usage the caller would reach (for example "seats after this
invite") and reads nothing back from the callers, so there is no dependency cycle between
billing and the modules it meters. Usage is never counted twice: payments, AI interactions
and accounts are the system of record, and statements are computed from them.

### Localisation and regional settings (Phase 3)

```
organizations.base_currency / time_zone / default_locale     tenant defaults (SAR, Asia/Riyadh, en)
users.locale (null = organisation default) / users.calendar   personal display preferences
GET  /api/v1/account/me             includes preferences (effective locale, calendar, time zone, currency)
PUT  /api/v1/account/preferences    user language and calendar (audited)
PUT  /api/v1/organization/settings  tenant currency, time zone, default language (USER_MANAGE, audited)
GET  /api/v1/analytics/fx           indicative per-USD rates for showing USD aggregates in the base currency
```

Timestamps stay UTC in the database and the API. Conversion to the tenant time zone and
the Hijri calendar happens only when the console formats a value.
```

### Indicative FX rates
- `analytics.domain.FxRates` holds an immutable snapshot (per-USD rates, asOf, source) that is swapped atomically. It starts from a built-in table. USD, SAR (3.75) and AED (3.6725) are pegs and are never overridden.
- `FxRateService` fetches the ECB daily reference rates (`EcbFxRateSource`; EUR base converted to per-USD as X/USD). It stores them in `fx_rates` (global, no RLS), applies them and audits `FX_RATES_REFRESHED`.
- `FxRateJobs` loads the latest stored day at start-up. It refreshes at 16:30 Europe/Berlin on weekdays (ShedLock) and reloads 15 minutes later on every instance. Tests use the offline `BuiltInFxRateSource`.
- SQL conversion fragments (`FxRates.sqlToUsd`) are built per query, so a refresh applies without a restart. Rates are for display, risk and impact only, never for settlement.

### ISO 20022 exports (`iso20022` module)
- Reads payments only through `PaymentQueryUseCase`, and the org time zone through `OrganizationDirectoryUseCase`.
- `TransactionStatus` maps the payment lifecycle to pacs.002 TxSts:
  - INITIATED, RETRY_PENDING and RETRY_IN_PROGRESS map to PDNG.
  - AUTHORIZED maps to ACTC.
  - CAPTURED and PROCESSING map to ACSP.
  - SETTLED maps to ACSC.
  - FAILED and RETRY_FAILED map to RJCT, with the failure code in StsRsnInf/Rsn/Prtry.
  - CANCELLED maps to CANC.
  - REFUNDED and CHARGEBACK map to ACSC with AddtlInf.
- `pacs.002.001.10` covers one payment (`GET /api/v1/payments/{ref}/iso20022/pacs002`). EndToEndId is the merchant reference and TxId is the PayOps360 reference.
- `camt.053.001.08` (`GET /api/v1/reports/iso20022/camt053`) has one Stmt per currency.
  - Entries are payments that reached their current status in the period: SETTLED is a credit (CRDT); REFUNDED and CHARGEBACK are debits (DBIT).
  - Each entry is booked on that date in the org time zone, with status BOOK.
  - Each Stmt has TxsSummry totals and a PERIOD_NET balance.
  - An export covers at most 31 days and 50,000 entries, and is audited as `ISO20022_EXPORTED`.
- Limits:
  - A refunded payment shows only its debit, not the original credit.
  - Output is not yet validated against the official XSDs.

### Provider connectors (`connector` module)
- `provider_connections` links a provider to Stripe or Checkout.com. Each connection has a public `endpoint_id`, an encrypted webhook secret and an optional encrypted API key.
- `POST /api/v1/webhooks/{stripe|checkout}/{endpointId}` checks the signature before reading the event:
  - Stripe: `Stripe-Signature`, with a timestamp tolerance of 5 minutes.
  - Checkout.com: `Cko-Signature`, a hex HMAC-SHA256 of the body.
- The webhook is deduplicated by provider event id. Only the event type and a SHA-256 of the payload are stored, never the raw payload.
- Events are normalised. The first event for a payment ingests it with idempotency key `<connector>:<externalId>`. Later events walk the payment state machine along the shortest legal path, so no transition is forced.
- Refunds go out through `ProviderGateway`: Stripe `/v1/refunds`, or Checkout.com `/payments/{id}/refunds`. Each call carries an idempotency key.
- Webhooks are rate limited per endpoint (3,000/min) and per IP (6,000/min).
- Provider events may lack a customer or card: the customer reference falls back to `guest:<connector>:<externalId>`, and the payment domain accepts a card payment without last 4 digits. The merchant REST API still requires last 4 for CARD payments.

### Refunds and disputes (`refund` module)
- Refunds use maker-checker: `REFUND_REQUEST` creates the request, and a different user with `REFUND_APPROVE` approves it (`FOUR_EYES_REQUIRED`).
- Only SETTLED payments can be refunded, and the total refunded can never exceed the payment amount.
- A full refund moves the payment to REFUNDED.
- Disputes go OPEN → EVIDENCE_SUBMITTED → WON, LOST or ACCEPTED. LOST and ACCEPTED move the payment to CHARGEBACK.
- Provider webhooks open, confirm and close refunds and disputes.

### Sanctions screening (`screening` module)
- OFAC SDN (with alt names) and the UN consolidated list are loaded into `sanctions_entries`. Refresh runs daily under ShedLock. A refresh that would drop more than 50% of a list is refused.
- An in-memory index is rebuilt after each refresh and re-synced every 5 minutes on each instance.
- Matching runs on normalised, token-sorted names: Latin diacritics are removed and Arabic letter variants are unified. The score is the best of Jaro-Winkler and token-set similarity, with a default threshold of 0.90. High-risk countries are matched separately.
- Payment ingest calls `CounterpartyScreeningPort` when it has a counterparty name or country. On a hit it stores rows in `screening_hits`, sets `payments.screening_status` and raises a HIGH alert.
- A screening error never blocks a payment: the payment gets `NOT_SCREENED`.
- The counterparty name is stored only on a hit (data minimisation).

### Single sign-on and SCIM (identity module)
- OIDC is configured per organisation (`sso_configurations`, `sso_domain_claims`). The login flow:
  - Uses authorization code with PKCE (S256), state and nonce. The state is bound to an HttpOnly `po_sso` cookie.
  - Validates the ID token against the issuer's JWKS: issuer, audience, expiry, nonce and verified email.
- Users can be provisioned just in time with the default role. SSO-only users have no password.
- Enforcement blocks password login for non-admins (`SSO_REQUIRED`). Admins keep password login as break-glass.
- SCIM 2.0 at `/scim/v2` (Users, Groups = roles) authenticates with a per-organisation bearer token, stored as SHA-256.
- Deprovisioning disables the user and revokes their sessions. SCIM can never remove the last active admin.

### Scheduled jobs (cluster-safe)

| Job | Interval | Purpose |
|---|---|---|
| `ProviderHealthJob` | 1 min | 15-minute rolling health per provider vs SLA |
| `AnomalyScanJob` | 1 min | Robust anomaly detection, raises AI alerts |
| `StuckPaymentJob` | 1 min | Flags payments exceeding per-state time budgets |
| `AlertAutoResolveJob` | 2 min | Resolves alerts quiet for 15 min |
| `StatementFreezeJob` | hourly | Freezes each tenant's last closed month once (months close in each tenant's time zone) |

### Data model

Flyway migrations V1 to V11 (V11: regional settings, `billing_plans`, `billing_subscriptions`,
`billing_statements`; plans are read-only and statements append-only for the runtime role, both
subscription and statement tables are under row-level security). The baseline (`V1__baseline_schema.sql`) defines:
- identity primary keys, UUID public ids, `organization_id` on every business table;
- `TIMESTAMPTZ` timestamps, `NUMERIC(19,4)` money, JSONB for risk factors and AI recommendations;
- partial indexes for hot paths.

## Frontend: Next.js 16 App Router

```
app/(auth)/login              multi-step sign-in: credentials → MFA / enrolment → recovery codes
app/(console)/*               authenticated console (AppShell: nav, command palette, copilot drawer, live stream)
components/ui                 design-system primitives (Small World-inspired lime on navy)
components/{dashboard,ai,...} feature components
lib/api                       typed endpoint client, single-flight token refresh
lib/auth                      in-memory session store
lib/live                      authenticated SSE client with back-off
proxy.ts                      optimistic auth redirect (Next 16 proxy)
i18n/, messages/{en,ar}/      next-intl without URL prefix: po_locale cookie, one JSON file per namespace
lib/region.ts, lib/utils.ts   locale, time-zone, calendar and reporting-currency aware formatters
components/ui/confirm.tsx     styled confirm dialog; lib/toast.ts wraps sonner toasts
```

- Language comes from the `po_locale` cookie (set from the user's saved preference after sign-in,
  or by the switcher on the sign-in pages), else `Accept-Language`. `<html lang dir>` is set on the
  server, so the first paint is already right-to-left for Arabic. Layout uses logical utilities
  (`ms-`, `pe-`, `start-`, `text-start`).
- `npm run check:messages` (CI) fails when English and Arabic message keys differ.
- The theme is applied before first paint by an inline script that carries the request's CSP nonce.

- TanStack Query handles server state, Zustand handles UI and session state, ECharts draws charts, Framer Motion animates.
- All API calls are same-origin (`/api/v1/*` rewrite), so the refresh cookie stays first-party and `SameSite=Strict`.

## Running locally

See the root [README](../README.md).
