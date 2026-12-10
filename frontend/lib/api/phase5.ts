import { api, apiDownload, apiUpload, qs } from "./client";
import type { Page } from "@/types/api";

// ------------------------------------------------------------------ payouts
export type PayoutBatchStatus = "DRAFT" | "PENDING_APPROVAL" | "APPROVED" | "PROCESSING" | "COMPLETED" | "PARTIALLY_FAILED" | "FAILED" | "REJECTED" | "CANCELLED";
export type PayoutItemStatus = "PENDING" | "PROCESSING" | "RETRY" | "SUBMITTED" | "SUCCEEDED" | "FAILED" | "CANCELLED";
export type BeneficiaryScreeningStatus = "CLEAR" | "POTENTIAL_MATCH" | "CONFIRMED_MATCH" | "FALSE_POSITIVE" | "NOT_SCREENED" | string;
export interface Beneficiary {
  id: number; name: string; iban: string; country: string; currency: string; bankCode?: string; bankName?: string;
  email?: string; reference?: string; screeningStatus: BeneficiaryScreeningStatus; screeningDetail?: string;
  screenedAt?: string; reviewedByEmail?: string; reviewNote?: string; active: boolean; blocksPayout: boolean;
  createdAt: string; version: number;
}
export interface BeneficiaryInput { name: string; iban: string; country?: string; currency?: string; email?: string; reference?: string }
export interface PayoutBatch {
  id: number; reference: string; name?: string; source: string; status: PayoutBatchStatus; secondApprovalRequired: boolean;
  awaitingSecondApproval: boolean; createdByEmail?: string; firstApprovedByEmail?: string; approvedByEmail?: string;
  decidedByEmail?: string; decisionNote?: string; submittedAt?: string; completedAt?: string; itemCount: number;
  succeededCount: number; failedCount: number; totals: Record<string, number>; createdAt: string; version: number;
}
export interface PayoutItem {
  id: number; lineNo: number; beneficiaryId: number; beneficiaryName: string; iban: string; country: string; amount: number;
  currency: string; endToEndId: string; remittance?: string; status: PayoutItemStatus; attempts: number;
  externalId?: string; failureCode?: string; failureReason?: string; completedAt?: string; beneficiaryBlocked: boolean;
}
export interface PayoutBatchDetail { batch: PayoutBatch; items: PayoutItem[]; blockedBeneficiaries: number }
export interface PayoutItemInput { beneficiaryId?: number; name?: string; iban?: string; country?: string; currency?: string; amount: string; email?: string; reference?: string }
export interface PayoutPreview { rows: Record<string, unknown>[]; errors: { line: number; message: string }[]; totals: Record<string, number>; maxRows: number; valid: boolean; validRows: number }
export interface PayoutSettings { debtorName?: string; debtorIban?: string; debtorBic?: string; approvalThresholds: Record<string, number>; maxBatchItems: number }

export const payoutsApi = {
  batches: (f: { status?: PayoutBatchStatus; page?: number; size?: number }) => api<Page<PayoutBatch>>(`/payouts/batches${qs({ ...f })}`),
  kpis: () => api<Record<string, number>>("/payouts/kpis"),
  batch: (id: number) => api<PayoutBatchDetail>(`/payouts/batches/${id}`),
  create: (name: string | undefined, items: PayoutItemInput[], submit: boolean) =>
    api<PayoutBatch>("/payouts/batches", { method: "POST", body: { name, items, submit } }),
  previewCsv: (file: File) => { const f = new FormData(); f.append("file", file); return apiUpload<PayoutPreview>("/payouts/batches/csv/preview", f); },
  createCsv: (file: File, name: string | undefined, submit: boolean) => {
    const f = new FormData(); f.append("file", file);
    return apiUpload<PayoutBatch>(`/payouts/batches/csv${qs({ name, submit })}`, f);
  },
  submit: (id: number) => api<PayoutBatch>(`/payouts/batches/${id}/submit`, { method: "POST", body: {} }),
  approve: (id: number) => api<PayoutBatch>(`/payouts/batches/${id}/approve`, { method: "POST", body: {} }),
  reject: (id: number, reason: string) => api<PayoutBatch>(`/payouts/batches/${id}/reject`, { method: "POST", body: { reason } }),
  cancel: (id: number) => api<PayoutBatch>(`/payouts/batches/${id}/cancel`, { method: "POST", body: {} }),
  pain001: (id: number) => apiDownload(`/payouts/batches/${id}/pain001`),
  beneficiaries: (f: { q?: string; page?: number; size?: number }) => api<Page<Beneficiary>>(`/payouts/beneficiaries${qs({ ...f })}`),
  createBeneficiary: (b: BeneficiaryInput) => api<Beneficiary>("/payouts/beneficiaries", { method: "POST", body: b }),
  archiveBeneficiary: (id: number) => api<Beneficiary>(`/payouts/beneficiaries/${id}/archive`, { method: "POST", body: {} }),
  rescreen: (id: number) => api<Beneficiary>(`/payouts/beneficiaries/${id}/rescreen`, { method: "POST", body: {} }),
  reviewBeneficiary: (id: number, decision: "CLEAR" | "BLOCK", note: string) =>
    api<Beneficiary>(`/payouts/beneficiaries/${id}/screening-review`, { method: "POST", body: { decision, note } }),
  validateIban: (iban: string) => api<{ valid: boolean; formatted?: string; country?: string; bankName?: string; errorMessage?: string }>("/payouts/iban/validate", { method: "POST", body: { iban } }),
  settings: () => api<PayoutSettings>("/payouts/settings"),
  saveSettings: (s: Omit<PayoutSettings, "maxBatchItems">) => api<PayoutSettings>("/payouts/settings", { method: "PUT", body: s }),
};

// ------------------------------------------------------------------ smart routing
export type RoutingStrategy = "PRIORITY" | "WEIGHTED" | "LOWEST_COST" | "HIGHEST_SUCCESS" | string;
export interface RoutingConditions { currencies?: string[]; methods?: string[]; countries?: string[]; minAmount?: number | null; maxAmount?: number | null; customerPrefix?: string | null }
export interface RoutingTarget { providerCode: string; weight: number }
export interface RoutingRule {
  id: number; name: string; priority: number; enabled: boolean; defaultRule: boolean; conditions: RoutingConditions;
  strategy: RoutingStrategy; targets: RoutingTarget[]; updatedBy?: string; updatedAt?: string; version: number;
}
export interface RoutingRuleInput { name: string; enabled?: boolean; defaultRule?: boolean; conditions: RoutingConditions; strategy: RoutingStrategy; targets: RoutingTarget[]; version?: number }
export interface RoutingCandidate { providerCode: string; rank: number; verdict: string; eligible: boolean; score?: number; detail?: string }
export interface RoutingSimulation { chosenProvider?: string; ruleId?: number; ruleName?: string; strategy?: string; candidates: RoutingCandidate[]; eligibleOrder: string[]; reasons: string[] }
export interface RoutingDecision extends RoutingSimulation { paymentReference: string; failedOver: boolean; createdAt: string }

export const routingApi = {
  rules: () => api<RoutingRule[]>("/routing/rules"),
  create: (r: RoutingRuleInput) => api<RoutingRule>("/routing/rules", { method: "POST", body: r }),
  update: (id: number, r: RoutingRuleInput) => api<RoutingRule>(`/routing/rules/${id}`, { method: "PUT", body: r }),
  remove: (id: number) => api<void>(`/routing/rules/${id}`, { method: "DELETE" }),
  reorder: (ids: number[]) => api<RoutingRule[]>("/routing/rules/order", { method: "PUT", body: { ids } }),
  simulate: (b: { amount: number; currency: string; method?: string; country?: string; customerRef?: string }) =>
    api<RoutingSimulation>("/routing/simulate", { method: "POST", body: b }),
  providers: () => api<Record<string, unknown>[]>("/routing/providers"),
  decision: (reference: string) => api<RoutingDecision>(`/routing/decisions/${encodeURIComponent(reference)}`),
};

// ------------------------------------------------------------------ fraud rules engine
export type FraudRuleType = "VELOCITY_COUNT" | "VELOCITY_AMOUNT" | "AMOUNT_ABOVE" | "COUNTRY_IN_LIST" | "CUSTOMER_IN_LIST" | "BIN_IN_LIST" | "NEW_CUSTOMER_HIGH_AMOUNT" | "CURRENCY_MISMATCH" | "UNUSUAL_HOUR" | "MODEL_SCORE_ABOVE";
export const FRAUD_RULE_TYPES: FraudRuleType[] = ["VELOCITY_COUNT", "VELOCITY_AMOUNT", "AMOUNT_ABOVE", "COUNTRY_IN_LIST", "CUSTOMER_IN_LIST", "BIN_IN_LIST", "NEW_CUSTOMER_HIGH_AMOUNT", "CURRENCY_MISMATCH", "UNUSUAL_HOUR", "MODEL_SCORE_ABOVE"];
export interface FraudRule {
  id?: string; name: string; type: FraudRuleType; weight: number; enabled: boolean; mode: "ACTIVE" | "SHADOW";
  threshold?: number | null; windowMinutes?: number | null; currency?: string | null; values?: string[]; startHour?: number | null; endHour?: number | null;
}
export interface FraudThresholds { reviewAt: number; blockAt: number }
export interface FraudRuleSet { version: number; rules: FraudRule[]; thresholds: FraudThresholds; note?: string; createdBy?: string; createdAt?: string }
export type FraudCaseStatus = "PENDING" | "APPROVED" | "DECLINED" | "BLOCKED" | "SHADOW";
export interface FraudCase {
  id: number; paymentReference: string; decision: "ALLOW" | "REVIEW" | "BLOCK"; status: FraudCaseStatus; score: number;
  ruleSetVersion?: number; reasons: string[]; amount: number; currency: string; customerRef?: string; country?: string;
  reviewedBy?: string; reviewNote?: string; reviewedAt?: string; createdAt: string;
}
export interface FraudListEntry { id: number; listType: "BLOCK" | "ALLOW"; kind: "CUSTOMER" | "COUNTRY" | "BIN" | "EMAIL_DOMAIN"; value: string; note?: string; expiresAt?: string; createdBy?: string; createdAt: string }

export const fraudApi = {
  rules: () => api<FraudRuleSet>("/fraud/rules"),
  history: () => api<FraudRuleSet[]>("/fraud/rules/history"),
  publish: (s: { rules: FraudRule[]; reviewAt: number; blockAt: number; note?: string }) => api<FraudRuleSet>("/fraud/rules", { method: "PUT", body: s }),
  backtest: (ruleSet: { rules: FraudRule[]; reviewAt: number; blockAt: number }, days = 30) =>
    api<Record<string, unknown>>("/fraud/backtest", { method: "POST", body: { ruleSet, days } }),
  lists: () => api<FraudListEntry[]>("/fraud/lists"),
  addList: (e: { listType: string; kind: string; value: string; note?: string }) => api<FraudListEntry>("/fraud/lists", { method: "POST", body: e }),
  removeList: (id: number) => api<void>(`/fraud/lists/${id}`, { method: "DELETE" }),
  cases: (f: { status?: FraudCaseStatus; page?: number; size?: number }) => api<Page<FraudCase>>(`/fraud/cases${qs({ ...f })}`),
  review: (id: number, decision: "APPROVE" | "DECLINE", note: string) => api<unknown>(`/fraud/cases/${id}/review`, { method: "POST", body: { decision, note } }),
};

// ------------------------------------------------------------------ AML monitoring
export type AmlCaseStatus = "OPEN" | "INVESTIGATING" | "ESCALATED" | "REPORTED" | "CLOSED_FALSE_POSITIVE";
export interface AmlCase {
  id: number; reference: string; customerRef: string; status: AmlCaseStatus; severity: string; assigneeEmail?: string;
  slaDueAt?: string; escalatedByEmail?: string; strReference?: string; strFiledAt?: string; closedByEmail?: string; createdAt: string; version: number;
}
export interface AmlCaseSummary { amlCase: AmlCase; alertCount: number; rules: string[]; lastAlertAt?: string; overdue: boolean }
export interface AmlCaseDetail {
  amlCase: AmlCase; overdue: boolean; allowedTransitions: AmlCaseStatus[];
  alerts: { id: number; paymentReference: string; rule: string; severity: string; reason: string; amountSar?: number; observedAt: string }[];
  transactions: { reference: string; amount: number; currency: string; country?: string; status: string; createdAt: string }[];
  events: { id: number; type: string; fromStatus?: string; toStatus?: string; note?: string; actorEmail?: string; createdAt: string }[];
}
export interface AmlRule {
  type: string; enabled: boolean; severity: string; params: string[]; amountThreshold?: number | null; windowHours?: number | null;
  countThreshold?: number | null; dormantDays?: number | null; countries?: string[]; custom: boolean; updatedBy?: string;
}

export const amlApi = {
  cases: (f: { status?: AmlCaseStatus; overdue?: boolean; assignedToMe?: boolean; page?: number; size?: number }) => api<Page<AmlCaseSummary>>(`/aml/cases${qs({ ...f })}`),
  kpis: () => api<Record<string, number>>("/aml/kpis"),
  get: (id: number) => api<AmlCaseDetail>(`/aml/cases/${id}`),
  transition: (id: number, status: AmlCaseStatus, note: string, version: number) =>
    api<AmlCaseDetail>(`/aml/cases/${id}/transition`, { method: "POST", body: { status, note, version } }),
  report: (id: number, strReference: string, note: string, version: number) =>
    api<AmlCaseDetail>(`/aml/cases/${id}/report`, { method: "POST", body: { strReference, filedAt: new Date().toISOString(), note, version } }),
  assign: (id: number, assigneeEmail: string | null) => api<AmlCaseDetail>(`/aml/cases/${id}/assign`, { method: "POST", body: { assigneeEmail } }),
  note: (id: number, note: string) => api<AmlCaseDetail>(`/aml/cases/${id}/notes`, { method: "POST", body: { note } }),
  str: (id: number, format: "XML" | "CSV" = "XML") => apiDownload(`/aml/cases/${id}/str${qs({ format })}`),
  rules: () => api<{ rules: AmlRule[]; jurisdictionSource: string }>("/aml/rules"),
  updateRule: (type: string, r: Partial<AmlRule> & { enabled: boolean }) => api<AmlRule>(`/aml/rules/${type}`, { method: "PUT", body: r }),
  resetRule: (type: string) => api<AmlRule>(`/aml/rules/${type}`, { method: "DELETE" }),
};

// ------------------------------------------------------------------ operations and status page
export type ComponentStatus = "OPERATIONAL" | "DEGRADED" | "PARTIAL_OUTAGE" | "MAJOR_OUTAGE";
export const STATUS_COMPONENTS = ["API", "DATABASE", "REDIS", "BACKGROUND_JOBS", "OUTBOUND_EMAIL"] as const;
export interface StatusUpdate { id?: number; state: string; bodyEn: string; bodyAr?: string; createdAt: string }
export interface StatusIncident {
  id: string; kind: "INCIDENT" | "MAINTENANCE"; state: string; impact: ComponentStatus; titleEn: string; titleAr?: string; components: string[];
  scheduledStart?: string; scheduledEnd?: string; startedAt?: string; resolvedAt?: string; updatedAt: string; updates: StatusUpdate[];
}
export interface StatusComponentView { id: string; status: ComponentStatus; probeStatus?: string; probeDetail?: string; maintenance: boolean; override?: { status: string; reasonEn: string; expiresAt?: string } | null }
export interface PublicStatus {
  overall: ComponentStatus; generatedAt: string; components: { id: string; status: ComponentStatus; maintenance: boolean; noteEn?: string; noteAr?: string }[];
  activeIncidents: StatusIncident[]; maintenance: StatusIncident[]; recent: StatusIncident[];
}

export const opsApi = {
  capabilities: () => api<{ statusManagement: boolean; evidenceExport: boolean }>("/ops/capabilities"),
  components: () => api<StatusComponentView[]>("/ops/status/components"),
  incidents: () => api<StatusIncident[]>(`/ops/status/incidents${qs({ includeClosed: true })}`),
  create: (b: { kind: string; titleEn: string; titleAr?: string; impact: ComponentStatus; components: string[]; scheduledStart?: string; scheduledEnd?: string; messageEn: string; messageAr?: string }) =>
    api<StatusIncident>("/ops/status/incidents", { method: "POST", body: b }),
  update: (id: string, b: { state?: string; messageEn: string; messageAr?: string }) => api<StatusIncident>(`/ops/status/incidents/${id}/updates`, { method: "POST", body: b }),
  resolve: (id: string, b: { messageEn: string; messageAr?: string }) => api<StatusIncident>(`/ops/status/incidents/${id}/resolve`, { method: "POST", body: b }),
  setOverride: (component: string, b: { status: ComponentStatus; reasonEn: string; reasonAr?: string }) => api<unknown>(`/ops/status/overrides/${component}`, { method: "PUT", body: b }),
  clearOverride: (component: string) => api<void>(`/ops/status/overrides/${component}`, { method: "DELETE" }),
  evidence: () => apiDownload("/ops/evidence"),
};

/** Public, unauthenticated status page data. */
export async function fetchPublicStatus(): Promise<PublicStatus> {
  const res = await fetch("/api/v1/public/status", { cache: "no-store" });
  if (!res.ok) throw new Error("HTTP " + res.status);
  const json = await res.json();
  return json.data as PublicStatus;
}

// ------------------------------------------------------------------ goAML

export interface GoAmlSettings {
  rentityId?: string; rentityBranch?: string; reportingFirstName?: string; reportingLastName?: string; reportingEmail?: string;
  reportingOccupation?: string; currencyCodeLocal: string; fundsCode?: string; transmodeCodes: Record<string, string>;
  indicatorCodes: Record<string, string>; submissionMode: "MANUAL" | "HTTPS"; credentialStored: boolean; updatedAt?: string; updatedByEmail?: string;
}
export interface GoAmlSettingsView { settings: GoAmlSettings; gatewayConfigured: boolean; gaps: string[] }
export type GoAmlSettingsInput = Omit<GoAmlSettings, "credentialStored" | "updatedAt" | "updatedByEmail"> & { credential?: string };
export interface StrReadiness { ready: boolean; gaps: string[]; customersWithoutKyc: string[] }
export interface StrSubmission { mode: string; success: boolean; httpStatus?: number; fiuReference?: string; responseExcerpt?: string; submittedByEmail: string; submittedAt: string }

export const goAmlApi = {
  settings: () => api<GoAmlSettingsView>("/aml/goaml/settings"),
  update: (s: GoAmlSettingsInput) => api<GoAmlSettingsView>("/aml/goaml/settings", { method: "PUT", body: s }),
  readiness: (id: number) => api<StrReadiness>(`/aml/cases/${id}/str/readiness`),
  submit: (id: number) => api<{ success: boolean; httpStatus?: number; fiuReference?: string; detail?: string }>(`/aml/cases/${id}/str/submit`, { method: "POST", body: {} }),
  submissions: (id: number) => api<StrSubmission[]>(`/aml/cases/${id}/str/submissions`),
};

// ------------------------------------------------------------------ bank host-to-host

export interface BankFile { id: number; direction: "OUT" | "IN"; fileName: string; messageId?: string; itemCount: number; status: string; detail?: string; createdAt: string }
export interface BankImportResult { succeeded: number; failed: number; pending: number; unmatched: number }

export const bankRailApi = {
  files: () => api<BankFile[]>("/payouts/bank-files"),
  uploadStatus: (file: File) => {
    const form = new FormData();
    form.append("file", file);
    return apiUpload<BankImportResult>("/payouts/bank-status", form);
  },
};
