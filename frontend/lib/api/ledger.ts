import { api, qs } from "./client";
import type { Page } from "@/types/api";

export type AccountType = "ASSET" | "LIABILITY" | "EQUITY" | "INCOME" | "EXPENSE";
export type EntryKind = "PAYMENT_CAPTURE" | "PAYMENT_SETTLE" | "REFUND" | "CHARGEBACK" | "PAYOUT" | "MANUAL" | "REVERSAL";
export interface LedgerAccount { id: number; code: string; name: string; type: AccountType; system: boolean; active: boolean; createdAt: string }
export interface EntryLine { accountCode: string; accountName: string; currency: string; debit: number; credit: number }
export interface LedgerEntry {
  id: number; kind: EntryKind; sourceRef?: string; description: string; effectiveAt: string; postedAt: string;
  postedByEmail: string; reversesEntryId?: number; reversedByEntryId?: number; lines: EntryLine[];
}
export interface TrialBalanceRow { accountCode: string; accountName: string; type: AccountType; currency: string; debit: number; credit: number; balance: number }
export interface TrialBalance { asOf: string; rows: TrialBalanceRow[]; totals: Record<string, { debit: number; credit: number }>; balanced: boolean }
export interface PeriodLock { lockedThrough: string; lockedByEmail: string; updatedAt: string }
export interface LineInput { account: string; currency: string; debit?: string; credit?: string }

export const ledgerApi = {
  accounts: () => api<LedgerAccount[]>("/ledger/accounts"),
  createAccount: (a: { code: string; name: string; type: AccountType }) => api<LedgerAccount>("/ledger/accounts", { method: "POST", body: a }),
  trialBalance: (f: { asOf?: string; currency?: string }) => api<TrialBalance>(`/ledger/trial-balance${qs({ ...f })}`),
  entries: (f: { kind?: EntryKind; account?: string; currency?: string; sourceRef?: string; page?: number; size?: number }) =>
    api<Page<LedgerEntry>>(`/ledger/entries${qs({ ...f })}`),
  post: (e: { description: string; effectiveAt?: string; lines: LineInput[] }) => api<LedgerEntry>("/ledger/entries", { method: "POST", body: e }),
  reverse: (id: number, reason: string) => api<LedgerEntry>(`/ledger/entries/${id}/reverse`, { method: "POST", body: { reason } }),
  periodLock: () => api<PeriodLock | null>("/ledger/period-lock"),
  lock: (lockedThrough: string) => api<PeriodLock>("/ledger/period-lock", { method: "PUT", body: { lockedThrough } }),
};
