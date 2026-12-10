import { api, ApiRequestError, qs, refreshSession } from "@/lib/api/client";
import { useSession } from "@/lib/auth/session";
import type {
  ApiEnvelope, ConnectorConnection, ConnectorCreateInput, ConnectorEvent, ConnectorUpdateInput, FxTable, Page,
  SanctionsOverview, SanctionsRefreshOutcome, ScreeningCheckResult, ScreeningHit, ScreeningHitStatus,
  ScreeningReviewResult,
} from "@/types/api";

/** Provider connections (Stripe, Checkout.com). Secrets are write-only. */
export const connectorsApi = {
  list: () => api<ConnectorConnection[]>("/connectors"),
  create: (input: ConnectorCreateInput) => api<ConnectorConnection>("/connectors", { method: "POST", body: input }),
  update: (id: number, input: ConnectorUpdateInput) => api<ConnectorConnection>(`/connectors/${id}`, { method: "PUT", body: input }),
  deactivate: (id: number) => api<ConnectorConnection>(`/connectors/${id}`, { method: "DELETE" }),
  events: (id: number, limit = 50) => api<ConnectorEvent[]>(`/connectors/${id}/events${qs({ limit })}`),
};

/** Sanctions screening: hit review, list status and refresh, ad-hoc checks. */
export const screeningApi = {
  hits: (status?: ScreeningHitStatus, page = 0, size = 25) =>
    api<Page<ScreeningHit>>(`/screening/hits${qs({ status, page, size })}`),
  review: (id: number, decision: Exclude<ScreeningHitStatus, "OPEN">, note: string) =>
    api<ScreeningReviewResult>(`/screening/hits/${id}/review`, { method: "POST", body: { decision, note } }),
  lists: () => api<SanctionsOverview>("/screening/lists"),
  refreshLists: () => api<SanctionsRefreshOutcome[]>("/screening/lists/refresh", { method: "POST" }),
  check: (name: string, country?: string) =>
    api<ScreeningCheckResult>("/screening/check", { method: "POST", body: { name, country: country || undefined } }),
};

export const fxAdminApi = {
  refresh: () => api<FxTable>("/analytics/fx/refresh", { method: "POST" }),
};

/**
 * Downloads the ISO 20022 camt.053 statement for [from, to] (yyyy-mm-dd) and saves it as
 * <from>_<to>-camt053.xml. Errors arrive as the usual JSON envelope and are thrown as ApiRequestError.
 */
export async function downloadCamt053(from: string, to: string, currency?: string): Promise<void> {
  const path = `/api/v1/reports/iso20022/camt053${qs({ from, to, currency: currency || undefined })}`;
  const send = () => {
    const token = useSession.getState().accessToken;
    return fetch(path, {
      credentials: "same-origin",
      headers: { Accept: "application/xml", ...(token ? { Authorization: `Bearer ${token}` } : {}) },
    });
  };
  let res = await send();
  if (res.status === 401) {
    if (await refreshSession()) res = await send();
    else useSession.getState().expire();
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
  a.download = `${from}_${to}-camt053.xml`;
  a.click();
  URL.revokeObjectURL(url);
}

/** Backend error code of a failed request, if any. */
export function errorCode(error: unknown): string | undefined {
  return error instanceof ApiRequestError ? error.error.code : undefined;
}
