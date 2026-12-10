// Types mirror the backend REST contract (com.payops.*.adapter.in.web).

export type Severity = "LOW" | "MEDIUM" | "HIGH" | "CRITICAL";
export type RiskLevel = Severity;
export type Permission =
  | "PAYMENT_READ" | "PAYMENT_WRITE" | "PROVIDER_READ" | "PROVIDER_MANAGE" | "ALERT_READ" | "ALERT_MANAGE"
  | "INCIDENT_READ" | "INCIDENT_MANAGE" | "ANALYTICS_READ" | "AI_USE" | "USER_MANAGE" | "AUDIT_READ"
  | "NOTIFICATION_MANAGE" | "RECON_READ" | "RECON_MANAGE" | "BILLING_MANAGE"
  | "REFUND_REQUEST" | "REFUND_APPROVE" | "DISPUTE_MANAGE" | "CONNECTOR_MANAGE" | "SCREENING_REVIEW" | "SSO_MANAGE"
  | "PAYOUT_REQUEST" | "PAYOUT_APPROVE" | "SCHEDULE_MANAGE" | "ROUTING_MANAGE" | "FRAUD_MANAGE" | "FRAUD_REVIEW"
  | "AML_REVIEW" | "OPS_MANAGE" | "LEDGER_READ" | "LEDGER_MANAGE" | "KYC_MANAGE" | "KYC_REVIEW" | "DEVELOPER_MANAGE";
export type Role = "ADMIN" | "OPERATIONS_MANAGER" | "ANALYST" | "SUPPORT" | "AUDITOR";

export interface ApiError { code: string; message: string; fields?: Record<string, string>; correlationId?: string }
export interface ApiEnvelope<T> { success: boolean; data: T; error?: ApiError; timestamp: string }
export interface Page<T> { items: T[]; page: number; size: number; totalItems: number; totalPages: number }

// ---------------------------------------------------------------- identity
export interface User {
  id: string; email: string; fullName: string; role: Role; permissions: Permission[];
  status: UserStatus; mfaEnabled: boolean; mustChangePassword: boolean; locked: boolean;
  lastLoginAt?: string; createdAt: string;
}
export interface AuthResponse {
  status: "AUTHENTICATED" | "MFA_REQUIRED";
  accessToken?: string; accessTokenExpiresAt?: string; user?: User; organizationName?: string;
  challengeToken?: string; mfaEnrollmentRequired: boolean; recoveryCodes: string[];
}
export interface MfaEnrollment { secret: string; otpauthUri: string; emailCodeRequired?: boolean }
export interface Session { id: string; ipAddress?: string; userAgent?: string; createdAt: string; lastUsedAt: string; expiresAt: string; current: boolean }
export interface CreatedUser { user: User; temporaryPassword: string }
export type UserStatus = "ACTIVE" | "DISABLED" | "INVITED" | "PENDING_VERIFICATION";
export interface AuthConfig { selfSignupEnabled: boolean; passwordMinLength: number }
export interface Accepted { message: string }
export interface InvitationDetails { organizationName: string; email: string; fullName: string; role: Role; expiresAt: string }
export interface SignupInput { organizationName: string; fullName: string; email: string; password: string; baseCurrency: string }
export type MailStatus = "PENDING" | "SENT" | "FAILED" | "LOGGED";
export interface MailboxMessage {
  id: string; recipient: string; subject: string; category: string; status: MailStatus; attempts: number;
  lastError?: string; textBody?: string; htmlBody?: string; createdAt: string; sentAt?: string;
}

// ---------------------------------------------------------------- payments
export type PaymentStatus =
  | "INITIATED" | "AUTHORIZED" | "CAPTURED" | "PROCESSING" | "SETTLED" | "FAILED" | "RETRY_PENDING"
  | "RETRY_IN_PROGRESS" | "RETRY_FAILED" | "REFUNDED" | "CHARGEBACK" | "CANCELLED";
export type PaymentMethod = "CARD" | "DIGITAL_WALLET" | "BANK_TRANSFER" | "REAL_TIME_PAYMENT" | "CASH_PICKUP" | "BNPL";
export interface Payment {
  reference: string; merchantReference?: string; amount: number; currency: string; providerCode: string;
  providerName: string; customerRef: string; method: PaymentMethod; cardLast4?: string; country?: string;
  status: PaymentStatus; previousStatus?: PaymentStatus; statusChangedAt: string; failureCode?: string;
  failureMessage?: string; latencyMs?: number; retryCount: number; stuck: boolean; riskScore: number;
  riskLevel: RiskLevel; riskFactors: string[]; createdAt: string; updatedAt: string;
}
export interface PaymentEvent { fromStatus?: PaymentStatus; toStatus: PaymentStatus; reason?: string; errorCode?: string; actor?: string; occurredAt: string }
export interface PaymentDetails { payment: Payment; timeline: PaymentEvent[]; allowedTransitions: PaymentStatus[]; retryable: boolean }

// ---------------------------------------------------------------- providers
export type HealthStatus = "HEALTHY" | "DEGRADED" | "CRITICAL" | "UNKNOWN";
export type ProviderType = "CARD_ACQUIRER" | "PAYMENT_GATEWAY" | "DIGITAL_WALLET" | "BANK_TRANSFER" | "REAL_TIME_PAYMENTS" | "REMITTANCE_CORRIDOR" | "BNPL";
export interface Provider {
  id: number; code: string; name: string; type: ProviderType; region?: string; slaLatencyMs: number;
  slaSuccessRate: number; costBps: number; active: boolean;
  health: { status: HealthStatus; successRate?: number; avgLatencyMs?: number; p95LatencyMs?: number; volume: number; observedAt?: string };
}
export interface HealthSnapshot {
  providerId: number; windowStart: string; windowEnd: string; total: number; succeeded: number; failed: number;
  successRate: number; avgLatencyMs: number; p95LatencyMs: number; status: HealthStatus;
}

// ---------------------------------------------------------------- alerts & incidents
export type AlertStatus = "OPEN" | "ACKNOWLEDGED" | "RESOLVED";
export interface Alert {
  reference: string; type: string; severity: Severity; status: AlertStatus; source: "RULE" | "AI"; title: string;
  description?: string; providerCode?: string; paymentReference?: string; incidentReference?: string;
  metricValue?: number; threshold?: number; detectedAt: string; lastSeenAt: string; acknowledgedAt?: string;
  acknowledgedBy?: string; resolvedAt?: string; resolvedBy?: string; resolutionNote?: string;
}
export interface AlertSummary { open: number; acknowledged: number; resolvedLast24h: number; openBySeverity: Record<Severity, number> }

export type IncidentStatus = "OPEN" | "ACKNOWLEDGED" | "INVESTIGATING" | "RESOLVED";
export interface AiAnalysis { summary: string; rootCause: string; recommendations: string[]; confidence: number; engine: string; generatedAt: string }
export interface Incident {
  reference: string; title: string; description?: string; severity: Severity; status: IncidentStatus; providerCode?: string;
  affectedPayments: number; affectedAmount: number; openedAt: string; acknowledgedAt?: string; acknowledgedBy?: string;
  resolvedAt?: string; resolvedBy?: string; resolutionNote?: string; minutesToAcknowledge?: number;
  minutesToResolve?: number; aiAnalysis?: AiAnalysis; sla?: IncidentSla; escalationLevel: number;
}
/** Remaining seconds are negative once a deadline has passed; null once acknowledged / resolved. */
export interface IncidentSla {
  ackDueAt?: string; resolveDueAt?: string; ackBreached: boolean; resolveBreached: boolean;
  ackRemainingSeconds?: number; resolveRemainingSeconds?: number;
}
export interface SlaTarget { severity: Severity; ackMinutes: number; resolveMinutes: number; customized: boolean }
export type PostmortemStatus = "DRAFT" | "PUBLISHED";
export interface PostmortemTimelineItem { at: string; text: string }
export interface PostmortemActionItem { text: string; owner?: string; dueDate?: string; done: boolean }
export interface Postmortem {
  incidentReference: string; exists: boolean; status: PostmortemStatus; summary?: string; impact?: string; rootCause?: string;
  timeline: PostmortemTimelineItem[]; actionItems: PostmortemActionItem[]; aiEngine?: string; createdBy?: string;
  updatedBy?: string; publishedBy?: string; createdAt?: string; updatedAt?: string; publishedAt?: string;
}
export interface PostmortemInput {
  summary?: string; impact?: string; rootCause?: string; timeline: PostmortemTimelineItem[]; actionItems: PostmortemActionItem[];
}
export interface TimelineEntry { kind: string; message: string; actor?: string; occurredAt: string }
export interface IncidentDetails { incident: Incident; timeline: TimelineEntry[] }
export interface IncidentSummary {
  open: number; acknowledged: number; investigating: number; resolvedLast30Days: number; meanMinutesToAcknowledge?: number;
  meanMinutesToResolve?: number; activeSlaBreaches: number; slaAttainmentPercent?: number;
}

// ---------------------------------------------------------------- notifications
export type ChannelType = "EMAIL" | "SLACK" | "MS_TEAMS" | "WEBHOOK" | "PAGERDUTY";
export type NotificationEventType =
  | "ALERT_RAISED" | "INCIDENT_OPENED" | "INCIDENT_ESCALATED" | "INCIDENT_SLA_BREACHED" | "INCIDENT_RESOLVED" | "PROVIDER_DEGRADED"
  | "RECONCILIATION_EXCEPTIONS";
export type DeliveryStatus = "PENDING" | "SENT" | "FAILED";
export interface NotificationChannel {
  id: string; name: string; type: ChannelType; enabled: boolean; target: string; hasSigningSecret: boolean;
  createdBy?: string; createdAt: string; updatedAt: string;
}
export interface ChannelInput { name: string; type: ChannelType; enabled: boolean; target?: string; signingSecret?: string }
export interface NotificationRule {
  id: string; name: string; eventType: NotificationEventType; minSeverity: Severity; providerCode?: string;
  channelIds: string[]; enabled: boolean; createdAt: string; updatedAt: string;
}
export interface RuleInput { name: string; eventType: NotificationEventType; minSeverity: Severity; providerCode?: string; channelIds: string[]; enabled: boolean }
export interface EscalationLevel { level: number; delayMinutes: number; channelIds: string[] }
export interface EscalationPolicy {
  id: string; name: string; minSeverity: Severity; enabled: boolean; levels: EscalationLevel[]; createdAt: string; updatedAt: string;
}
export interface PolicyInput { name: string; minSeverity: Severity; enabled: boolean; levels: { delayMinutes: number; channelIds: string[] }[] }
export interface NotificationDelivery {
  id: string; channelId?: string; channelName: string; channelType: ChannelType; source: "RULE" | "ESCALATION" | "TEST";
  eventType: string; severity?: Severity; subjectType?: string; subjectReference?: string; title: string;
  status: DeliveryStatus; attempts: number; lastError?: string; nextAttemptAt?: string; createdAt: string; sentAt?: string;
}
export interface ChannelTestResult { success: boolean; detail: string; delivery: NotificationDelivery }

// ---------------------------------------------------------------- analytics
export interface Kpi { key: string; label: string; value: number; previous?: number; unit: string; changePercent?: number }
export interface WindowStats {
  total: number; succeeded: number; failed: number; inFlight: number; stuck: number; highRisk: number; volumeUsd: number;
  failedVolumeUsd: number; avgLatencyMs: number; p95LatencyMs: number; uniqueCustomers: number;
}
export interface Overview { from: string; to: string; kpis: Kpi[]; current: WindowStats; previous: WindowStats }
export interface TimeBucket { bucket: string; total: number; succeeded: number; failed: number; volumeUsd: number; avgLatencyMs: number }
export interface ProviderPerformance {
  providerId: number; code: string; name: string; total: number; succeeded: number; failed: number; successRate: number;
  avgLatencyMs: number; p95LatencyMs: number; volumeUsd: number; slaSuccessRate: number; slaLatencyMs: number; costBps: number;
}
export interface Breakdown { label: string; count: number; volumeUsd: number }
export interface Corridor { country: string; count: number; volumeUsd: number; successRate: number }

// ---------------------------------------------------------------- AI
export interface Anomaly { type: string; providerCode: string; providerName: string; metric: string; observed: number; baseline: number; deviationPercent: number; severity: Severity; explanation: string }
export interface Recommendation { priority: number; category: string; title: string; detail: string; action: string }
export interface ForecastPoint { at: string; expected: number; lower: number; upper: number }
export interface RoutingRanking { code: string; name: string; score: number; successRate: number; p95LatencyMs: number; costBps: number; rationale: string }
export interface Insights {
  healthScore: number; healthStatus: "OPTIMAL" | "WATCH" | "DEGRADED" | "CRITICAL"; headline: string; anomalies: Anomaly[];
  recommendations: Recommendation[]; forecast: ForecastPoint[]; routing: RoutingRanking[]; engine: string; generatedAt: string;
}
export interface CopilotReply { answer: string; toolsUsed: string[]; suggestions: string[]; engine: string; generatedAt: string; seal?: string }
export interface PaymentInsight {
  reference: string; status: string; failureCode?: string; failureCategory?: string; failureMeaning?: string;
  retryRecommended: boolean; retryAdvice: string; operatorAction?: string; customerMessage?: string; suggestedProvider?: string;
  riskSummary: string; riskFactors: string[]; narrative: string; engine: string; generatedAt: string;
}
export interface SearchInterpretation {
  statuses: PaymentStatus[]; provider?: string; method?: PaymentMethod; risk?: RiskLevel; currency?: string; minAmount?: number;
  maxAmount?: number; country?: string; lastHours?: number; stuck?: boolean; text?: string; explanation: string; engine: string;
}
export interface Briefing { markdown: string; engine: string; generatedAt: string }

// ---------------------------------------------------------------- audit
export interface AuditEntry { id: number; occurredAt: string; actor?: string; action: string; resourceType?: string; resourceId?: string; outcome: string; ipAddress?: string; details: Record<string, string>; hash: string }
export type AnchorCheck = "VERIFIED" | "MISMATCH" | "NOT_REACHED" | "NONE_YET" | "UNAVAILABLE" | "NOT_CONFIGURED";
export interface ChainVerification { intact: boolean; entriesChecked: number; firstBrokenEntryId?: number; anchor: AnchorCheck; anchoredEntryId?: number }

// ---------------------------------------------------------------- reconciliation
export type BatchStatus = "RECEIVED" | "MATCHING" | "COMPLETED" | "FAILED";
export type ReconExceptionType = "AMOUNT_MISMATCH" | "MISSING_IN_SETTLEMENT" | "MISSING_IN_LEDGER" | "DUPLICATE" | "FEE_OVERCHARGE";
export type ReconExceptionStatus = "OPEN" | "INVESTIGATING" | "RESOLVED" | "WRITTEN_OFF";
export type ResolutionReason =
  | "PROVIDER_CORRECTED" | "LEDGER_CORRECTED" | "TIMING_DIFFERENCE" | "REFUND_RECOVERED" | "FALSE_POSITIVE"
  | "MANUAL_MATCH" | "SETTLED_LATER" | "OTHER";
export type SettlementLineType = "SALE" | "REFUND" | "CHARGEBACK" | "FEE";
export type LineMatchStatus = "PENDING" | "MATCHED" | "AMOUNT_MISMATCH" | "MISSING_IN_LEDGER" | "DUPLICATE" | "FEE_ONLY";

export interface SettlementBatch {
  reference: string; providerCode: string; providerName: string; fileName: string; status: BatchStatus;
  totalLines: number; rejectedLines: number; processedLines: number; progressPercent: number; matched: number;
  amountMismatches: number; missingInLedger: number; missingInSettlement: number; duplicates: number; feeOvercharges: number;
  exceptions: number; matchRate?: number; grossAmountUsd: number; feeAmountUsd: number; periodStart?: string; periodEnd?: string;
  parseErrors: string[]; errorMessage?: string; uploadedBy?: string; createdAt: string; startedAt?: string; completedAt?: string;
}
export interface ReconException {
  reference: string; type: ReconExceptionType; status: ReconExceptionStatus; providerCode: string; providerName: string;
  batchReference?: string; paymentReference?: string; providerReference?: string; amountAtRisk: number; currency: string;
  amountAtRiskUsd: number; expectedAmount?: number; actualAmount?: number; detail?: string; assignee?: string;
  resolutionReason?: ResolutionReason; resolutionNote?: string; resolvedBy?: string; resolvedAt?: string;
  createdAt: string; updatedAt: string; ageHours: number;
}
export interface ReconExceptionDetails {
  exception: ReconException;
  line?: {
    lineNo: number; type: SettlementLineType; providerReference?: string; amount: number; currency: string; fee?: number;
    expectedFee?: number; fxRate?: number; settledAt: string; matchStatus: LineMatchStatus; matchMethod?: "EXACT" | "FUZZY" | "MANUAL";
  };
  payment?: { reference: string; merchantReference?: string; amount: number; currency: string; method: string; status: string; providerCode?: string; createdAt: string };
}
export interface ReconSummary {
  days: number; matchRate?: number; reconciledLines: number; matchedLines: number; batches: number; openExceptions: number;
  amountAtRiskUsd: number; feeLeakageUsd: number; openByType: Partial<Record<ReconExceptionType, number>>;
}
export interface MatchRatePoint { day: string; lines: number; matched: number; matchRate?: number }
export interface FeeRule { method?: string; currency?: string; percentage: number; fixedFee: number }
export interface FeeSchedule { providerCode: string; providerName: string; fallbackPercentage?: number; rules: FeeRule[]; updatedBy?: string; updatedAt?: string }
export interface ExceptionExplanation { reference: string; likelyCause: string; suggestedAction: string; checks: string[]; confidence: string; engine: string; generatedAt: string }

// ------------------------------------------------------------------ regional settings (Phase 3)
export type AppLocale = "en" | "ar";
export type DisplayCalendar = "GREGORIAN" | "HIJRI";
export interface RegionalProfile {
  /** The user's own choice; null follows the organisation default. */
  locale: AppLocale | null;
  effectiveLocale: AppLocale;
  calendar: DisplayCalendar;
  organizationDefaultLocale: AppLocale;
  timeZone: string;
  baseCurrency: string;
}
export interface FxTable { base: "USD"; rates: Record<string, number>; indicative: boolean }

// ------------------------------------------------------------------ billing (Phase 3)
export type PlanCode = "STARTER" | "GROWTH" | "ENTERPRISE" | string;
export type UsageMetric = "PAYMENTS" | "AI_TOKENS" | "SEATS";
export interface Plan {
  code: PlanCode;
  displayOrder: number;
  /** Minor units (halalas), VAT exclusive. */
  monthlyPriceMinor: number;
  currency: string;
  includedPayments: number | null;
  overagePer1000Minor: number;
  seatLimit: number | null;
  aiTokenLimit: number | null;
}
export interface Usage { payments: number; aiTokens: number; seats: number }
export interface StatementLine { code: "PLAN_FEE" | "PAYMENT_OVERAGE_PER_1000" | string; quantity: number; unitPriceMinor: number; amountMinor: number }
export interface Statement {
  period: string;
  planCode: PlanCode;
  currency: string;
  usage: Usage;
  lines: StatementLine[];
  subtotalMinor: number;
  vatMinor: number;
  totalMinor: number;
  frozen: boolean;
}
export interface BillingOverview {
  plan: Plan;
  period: string;
  periodStart: string;
  periodEnd: string;
  timeZone: string;
  usage: Usage;
  estimate: Statement;
}
export type PaymentSortField = "CREATED_AT" | "AMOUNT" | "STATUS" | "RISK_SCORE" | "CUSTOMER" | "LATENCY";

// ------------------------------------------------------------------ connectors-screening (Phase 4)
/** Rate metadata added to GET /analytics/fx (merges into FxTable above). asOf is null for the built-in table. */
export interface FxTable { asOf?: string | null; source?: string }

export type ConnectorType = "STRIPE" | "CHECKOUT" | "TAP";
export type ConnectorEnvironment = "SANDBOX" | "LIVE";
export type WebhookEventStatus = "PROCESSED" | "IGNORED" | "FAILED" | "DUPLICATE";
export interface ConnectorConnection {
  id: number; providerId: number; providerCode: string; providerName: string;
  connectorType: ConnectorType; environment: ConnectorEnvironment; active: boolean; settleOnCapture: boolean;
  hasApiKey: boolean; webhookUrl: string; createdAt: string; updatedAt: string; lastEventAt: string | null;
  eventsLast24h: Partial<Record<WebhookEventStatus, number>>;
}
export interface ConnectorCreateInput {
  providerCode: string; connectorType: ConnectorType; environment: ConnectorEnvironment;
  webhookSecret: string; apiKey?: string; settleOnCapture: boolean;
}
/** Omitted fields stay unchanged; apiKey "" removes the stored key. */
export interface ConnectorUpdateInput {
  webhookSecret?: string; apiKey?: string; environment?: ConnectorEnvironment; active?: boolean; settleOnCapture?: boolean;
}
export interface ConnectorEvent {
  id: number; externalEventId: string; eventType: string; status: WebhookEventStatus; detail: string | null;
  payloadSha256: string; receivedAt: string;
}

export type ScreeningListSource = "OFAC_SDN" | "UN_CONSOLIDATED" | "COUNTRY";
export type ScreeningHitStatus = "OPEN" | "FALSE_POSITIVE" | "CONFIRMED";
export type ScreeningOutcome = "CLEAR" | "POTENTIAL_MATCH" | "CONFIRMED_MATCH" | "NOT_SCREENED";
export interface ScreeningHit {
  id: number; organizationId: number; paymentReference: string; screenedName: string; screenedCountry: string | null;
  listSource: ScreeningListSource; listRef: string | null; matchedName: string | null; score: number;
  status: ScreeningHitStatus; reviewedBy: string | null; reviewNote: string | null; reviewedAt: string | null; createdAt: string;
}
export interface ScreeningReviewResult {
  hit: ScreeningHit; paymentFound: boolean; paymentScreeningStatus: string | null; paymentStatus: string | null; paymentNote: string | null;
}
export type SanctionsListVersionStatus = "APPLIED" | "UNCHANGED" | "REJECTED" | "FAILED";
export interface SanctionsListVersion {
  id: number; source: ScreeningListSource; fetchedAt: string; entryCount: number; sha256: string | null;
  status: SanctionsListVersionStatus; message: string | null;
}
export interface SanctionsListStatus {
  source: ScreeningListSource; entryCount: number; latestAttempt: SanctionsListVersion | null; lastApplied: SanctionsListVersion | null;
}
export interface SanctionsOverview { lists: SanctionsListStatus[]; indexedEntries: number; indexedNames: number; indexLoadedAt: string | null }
export interface SanctionsRefreshOutcome {
  source: ScreeningListSource; status: SanctionsListVersionStatus; entryCount: number; previousCount: number; message: string | null;
}
export interface ScreeningCandidate {
  listSource: ScreeningListSource; listRef: string; entryType: "INDIVIDUAL" | "ENTITY" | "VESSEL" | "OTHER"; primaryName: string;
  matchedName: string; countries: string[]; score: number; aboveThreshold: boolean;
}
export interface ScreeningCheckResult {
  status: ScreeningOutcome; threshold: number; countryHighRisk: boolean; listsLoaded: boolean; candidates: ScreeningCandidate[];
}

// ---------------------------------------------------------------- refunds-disputes (Phase 4)
export type RefundStatus = "REQUESTED" | "APPROVED" | "SUBMITTED" | "SUCCEEDED" | "FAILED" | "REJECTED";
/** requestedByEmail is "provider" for refunds the provider reported without a request. */
export interface Refund {
  id: number; paymentReference: string; amount: number; currency: string; reason?: string | null; status: RefundStatus;
  requestedBy?: number | null; requestedByEmail?: string | null; approvedBy?: number | null; approvedByEmail?: string | null;
  decidedAt?: string | null; externalRefundId?: string | null; failureReason?: string | null; processingNote?: string | null;
  createdAt: string; updatedAt: string; version: number;
}
export type DisputeStatus = "OPEN" | "EVIDENCE_SUBMITTED" | "WON" | "LOST" | "ACCEPTED";
export type DisputeOutcome = "WON" | "LOST" | "ACCEPTED";
/** openedBy is a user id or "provider". */
export interface Dispute {
  id: number; paymentReference: string; externalDisputeId?: string | null; reasonCode: string; amount: number;
  currency: string; status: DisputeStatus; dueBy?: string | null; evidenceNote?: string | null; openedBy?: string | null;
  resolutionNote?: string | null; resolvedAt?: string | null; createdAt: string; updatedAt: string; version: number;
}
export type PaymentScreeningStatus = "CLEAR" | "POTENTIAL_MATCH" | "CONFIRMED_MATCH" | "NOT_SCREENED";
/** Sanctions screening result on PaymentView (null when the payment was never screened). */
export interface Payment { screeningStatus?: PaymentScreeningStatus | null }

// ---------------------------------------------------------------- sso (Phase 4)
/** /api/v1/organization/sso. The client secret is write-only (hasClientSecret only). */
export interface ScimStatus { tokenActive: boolean; tokenCreatedAt: string | null; tokenLastUsedAt: string | null }
export interface SsoSettings {
  configured: boolean; issuer: string | null; clientId: string | null; hasClientSecret: boolean; emailDomains: string[];
  enforced: boolean; jitProvisioning: boolean; defaultRole: Role; active: boolean; updatedAt: string | null;
  redirectUri: string; scim: ScimStatus;
  /** Phase 5a: which protocol the organisation uses, and the SAML fields plus the SP values to give the IdP. */
  protocol: SsoProtocol; saml: SamlSettings;
}
export type SsoProtocol = "OIDC" | "SAML";
/** SAML signing certificates are public: the PEM is returned in full. */
export interface SamlCertificate { pem: string; subject: string; notAfter: string; sha256Fingerprint: string }
export interface SamlSettings {
  idpEntityId: string | null; ssoUrl: string | null; certificates: SamlCertificate[];
  spEntityId: string; acsUrl: string; metadataUrl: string;
}
export interface SamlMetadataImport { idpEntityId: string; ssoUrl: string; certificates: SamlCertificate[] }
/**
 * protocol defaults to OIDC. OIDC: issuer + clientId (clientSecret omitted or blank keeps the stored secret).
 * SAML: samlIdpEntityId + samlSsoUrl + one or two PEM samlCertificates. defaultRole may not be ADMIN.
 */
export interface SsoSettingsInput {
  protocol?: SsoProtocol; issuer?: string; clientId?: string; clientSecret?: string; emailDomains: string[]; enforced: boolean;
  jitProvisioning: boolean; defaultRole: Exclude<Role, "ADMIN">; active: boolean;
  samlIdpEntityId?: string; samlSsoUrl?: string; samlCertificates?: string[];
}
export interface SsoConnectionTest {
  ok: boolean; issuer: string | null; authorizationEndpoint: string | null; tokenEndpoint: string | null; jwksUri: string | null; error: string | null;
}
export interface IssuedScimToken { token: string; createdAt: string }

// ---------------------------------------------------------------- scheduled payments (Phase 5c)
export type ScheduleFrequency = "ONCE" | "DAILY" | "WEEKLY" | "MONTHLY" | "YEARLY";
export type ScheduleStatus = "ACTIVE" | "PAUSED" | "COMPLETED" | "CANCELLED";
export type ScheduleRunStatus = "PENDING" | "SUCCEEDED" | "FAILED" | "SKIPPED";
export type DayOfWeek = "MONDAY" | "TUESDAY" | "WEDNESDAY" | "THURSDAY" | "FRIDAY" | "SATURDAY" | "SUNDAY";
export type MonthName = "JANUARY" | "FEBRUARY" | "MARCH" | "APRIL" | "MAY" | "JUNE" | "JULY" | "AUGUST" | "SEPTEMBER" | "OCTOBER" | "NOVEMBER" | "DECEMBER";
/** timeOfDay is HH:mm in timeZone (the organisation's zone unless set). Dates are YYYY-MM-DD. */
export interface ScheduleRule {
  frequency: ScheduleFrequency; dayOfWeek?: DayOfWeek | null; dayOfMonth?: number | null; monthOfYear?: MonthName | null;
  startDate: string; endDate?: string | null; timeOfDay: string; timeZone?: string | null;
}
/** /api/v1/schedules. upcoming (next five runs) is filled on the detail endpoint only. */
export interface PaymentSchedule {
  id: number; name: string; amount: number; currency: string; method: PaymentMethod; providerCode: string; customerRef: string;
  description?: string | null; country?: string | null; rule: ScheduleRule & { timeZone: string }; maxOccurrences?: number | null;
  status: ScheduleStatus; nextRunAt?: string | null; lastRunAt?: string | null; occurrencesRun: number; consecutiveFailures: number;
  pauseReason?: string | null; createdByEmail: string; createdAt: string; updatedAt: string; upcoming: string[];
}
export interface PaymentScheduleInput {
  name: string; amount: number; currency?: string; method: PaymentMethod; providerCode: string; customerRef: string;
  description?: string; country?: string; rule: ScheduleRule; maxOccurrences?: number;
}
export interface ScheduleRun {
  id: number; scheduleId: number; occurrenceAt: string; status: ScheduleRunStatus; trigger: "SCHEDULED" | "MANUAL";
  paymentReference?: string | null; error?: string | null; createdAt: string; finishedAt?: string | null;
}
export interface SchedulePreview { timeZone: string; occurrences: string[] }
