import { api, apiDownload, qs } from "./client";
import type { StatementLine } from "@/types/api";

export type InvoiceStatus = "ISSUED" | "PAID" | "VOIDED";
export interface InvoiceParty { name: string; vatNumber?: string; crNumber?: string; address?: string; city?: string; postalCode?: string; country?: string; email?: string }
export interface Invoice {
  id: number; organizationId: number; number: string; kind: "INVOICE" | "CREDIT_NOTE"; invoiceType: "STANDARD" | "SIMPLIFIED";
  status: InvoiceStatus; period: string; originalInvoiceId?: number; currency: string; subtotalMinor: number; vatMinor: number;
  totalMinor: number; lines: StatementLine[]; seller: InvoiceParty; buyer: InvoiceParty; issuedAt: string; supplyDate: string;
  dueDate: string; qrTlv: string; paidAt?: string; paymentReference?: string; voidedAt?: string; voidReason?: string;
}
export interface BillingProfile { legalName: string; vatNumber?: string; crNumber?: string; addressLine?: string; city?: string; postalCode?: string; country?: string; billingEmail?: string }
export interface RevenueMonth { month: string; currency: string; invoicedMinor: number; vatMinor: number; creditedMinor: number; paidMinor: number; outstandingMinor: number; invoices: number }

export type ZatcaEnvironment = "SANDBOX" | "SIMULATION" | "PRODUCTION";
export interface ZatcaDocument { invoiceId: number; icv: number; uuid: string; invoiceHash: string; status: "PENDING" | "CLEARED" | "REPORTED" | "REJECTED"; warnings: string[]; errors: string[]; attempts: number; submittedAt?: string; qrTlv: string }
export interface ZatcaStatus { onboarded: boolean; environment?: ZatcaEnvironment; egsStatus?: string; egsSerial?: string; icv: number; activatedAt?: string; certificateExpiresAt?: string; detail?: string; documents: Record<string, number>; rejected: ZatcaDocument[] }

export const invoicesApi = {
  list: () => api<Invoice[]>("/billing/invoices"),
  get: (id: number) => api<Invoice>(`/billing/invoices/${id}`),
  profile: () => api<BillingProfile | null>("/billing/profile"),
  saveProfile: (p: BillingProfile) => api<BillingProfile>("/billing/profile", { method: "PUT", body: p }),
  all: (status?: InvoiceStatus) => api<Invoice[]>(`/billing/operator/invoices${qs({ status })}`),
  markPaid: (id: number, paymentReference: string) => api<Invoice>(`/billing/operator/invoices/${id}/paid`, { method: "POST", body: { paymentReference } }),
  void: (id: number, reason: string) => api<Invoice>(`/billing/operator/invoices/${id}/void`, { method: "POST", body: { reason } }),
  zatca: (id: number) => api<ZatcaDocument | null>(`/billing/invoices/${id}/zatca`),
  zatcaXml: (id: number) => apiDownload(`/billing/invoices/${id}/zatca/xml`),
  zatcaStatus: () => api<ZatcaStatus>("/billing/operator/zatca"),
  zatcaOnboard: (environment: ZatcaEnvironment, otp: string) => api<ZatcaStatus>("/billing/operator/zatca/onboard", { method: "POST", body: { environment, otp } }),
  zatcaResubmit: (id: number) => api<ZatcaDocument>(`/billing/operator/zatca/invoices/${id}/resubmit`, { method: "POST" }),
  revenue: (year: number) => api<RevenueMonth[]>(`/billing/operator/revenue${qs({ year })}`),
};
