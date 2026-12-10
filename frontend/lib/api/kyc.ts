import { api, qs } from "./client";
import type { Page } from "@/types/api";

export type KycStatus = "PENDING" | "VERIFIED" | "REJECTED" | "EXPIRED";
export type RiskLevel = "LOW" | "MEDIUM" | "HIGH";
export type PartyType = "INDIVIDUAL" | "BUSINESS";
export interface KycProfile {
  id: number; customerRef: string; partyType: PartyType; fullName: string; country?: string; dateOfBirth?: string;
  registrationNo?: string; status: KycStatus; riskLevel: RiskLevel; riskReasons: string[]; pepMatch: boolean;
  sanctionsMatch: boolean; screeningDetail?: string; lastScreenedAt?: string; provider?: string; providerRef?: string;
  providerStatus?: string; createdByEmail: string; decidedByEmail?: string; decisionNote?: string; verifiedAt?: string;
  nextReviewAt?: string; createdAt: string; updatedAt: string;
}
export interface KycEvent { id: number; type: string; fromStatus?: KycStatus; toStatus?: KycStatus; actor: string; note?: string; occurredAt: string }
export interface ProfileInput { customerRef: string; partyType: PartyType; fullName: string; country?: string; dateOfBirth?: string; registrationNo?: string }
export interface KycWebhook { configured: boolean; endpointId?: string; path?: string; secret?: string }

export const kycApi = {
  profiles: (f: { status?: KycStatus; risk?: RiskLevel; q?: string; page?: number; size?: number }) => api<Page<KycProfile>>(`/kyc/profiles${qs({ ...f })}`),
  upsert: (p: ProfileInput) => api<KycProfile>("/kyc/profiles", { method: "PUT", body: p }),
  events: (id: number) => api<KycEvent[]>(`/kyc/profiles/${id}/events`),
  decide: (id: number, decision: "VERIFY" | "REJECT", note: string) => api<KycProfile>(`/kyc/profiles/${id}/decision`, { method: "POST", body: { decision, note } }),
  rescreen: (id: number) => api<KycProfile>(`/kyc/profiles/${id}/rescreen`, { method: "POST", body: {} }),
  webhook: () => api<KycWebhook>("/kyc/webhook"),
  rotate: () => api<KycWebhook>("/kyc/webhook/rotate", { method: "POST", body: {} }),
};
