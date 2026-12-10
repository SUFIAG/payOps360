import { ApiRequestError, api, qs, refreshSession } from "./client";
import { useSession } from "@/lib/auth/session";
import type { ApiEnvelope, Dispute, DisputeOutcome, DisputeStatus, Page, Refund, RefundStatus } from "@/types/api";

const ref = (value: string) => encodeURIComponent(value);

/** Maker-checker refunds (/api/v1/refunds, /api/v1/payments/{ref}/refunds). Amounts are decimals in the payment currency. */
export const refundsApi = {
  list: (f: { status?: RefundStatus; page?: number; size?: number }) => api<Page<Refund>>(`/refunds${qs({ ...f })}`),
  forPayment: (reference: string) => api<Refund[]>(`/payments/${ref(reference)}/refunds`),
  request: (reference: string, amount: number, reason?: string) =>
    api<Refund>(`/payments/${ref(reference)}/refunds`, { method: "POST", body: { amount, reason } }),
  approve: (id: number) => api<Refund>(`/refunds/${id}/approve`, { method: "POST" }),
  reject: (id: number, reason?: string) => api<Refund>(`/refunds/${id}/reject`, { method: "POST", body: { reason } }),
};

export interface OpenDisputeInput { paymentReference: string; reasonCode: string; amount?: number; dueBy?: string }

/** Chargeback disputes (/api/v1/disputes). */
export const disputesApi = {
  list: (f: { status?: DisputeStatus; page?: number; size?: number }) => api<Page<Dispute>>(`/disputes${qs({ ...f })}`),
  get: (id: number) => api<Dispute>(`/disputes/${id}`),
  open: (input: OpenDisputeInput) => api<Dispute>("/disputes", { method: "POST", body: input }),
  submitEvidence: (id: number, note: string) => api<Dispute>(`/disputes/${id}/evidence`, { method: "POST", body: { note } }),
  resolve: (id: number, outcome: DisputeOutcome) => api<Dispute>(`/disputes/${id}/resolve`, { method: "POST", body: { outcome } }),
};

/**
 * Downloads the ISO 20022 pacs.002 status report for a payment as <reference>-pacs002.xml.
 * Errors come back in the usual JSON envelope even with Accept: application/xml.
 */
export async function downloadPacs002(reference: string, retried = false): Promise<void> {
  const token = useSession.getState().accessToken;
  const res = await fetch(`/api/v1/payments/${ref(reference)}/iso20022/pacs002`, {
    credentials: "same-origin",
    headers: { Accept: "application/xml", ...(token ? { Authorization: `Bearer ${token}` } : {}) },
  });
  if (res.status === 401 && !retried) {
    if (await refreshSession()) return downloadPacs002(reference, true);
    useSession.getState().expire();
  }
  if (!res.ok) {
    const text = await res.text().catch(() => "");
    let error: ApiEnvelope<unknown>["error"];
    try {
      error = text ? (JSON.parse(text) as ApiEnvelope<unknown>).error : undefined;
    } catch {
      error = undefined;
    }
    throw new ApiRequestError(res.status, error ?? { code: "HTTP_" + res.status, message: res.statusText || "Request failed" });
  }
  const url = URL.createObjectURL(await res.blob());
  const a = document.createElement("a");
  a.href = url;
  a.download = `${reference.replace(/[^A-Za-z0-9_-]/g, "")}-pacs002.xml`;
  a.click();
  URL.revokeObjectURL(url);
}
