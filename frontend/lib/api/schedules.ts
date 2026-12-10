import { api, qs } from "./client";
import type {
  Page, PaymentSchedule, PaymentScheduleInput, SchedulePreview, ScheduleRule, ScheduleRun, ScheduleStatus,
} from "@/types/api";

/** Scheduled and recurring payments (/api/v1/schedules). */
export const schedulesApi = {
  list: (f: { status?: ScheduleStatus; page?: number; size?: number }) => api<Page<PaymentSchedule>>(`/schedules${qs({ ...f })}`),
  get: (id: number) => api<PaymentSchedule>(`/schedules/${id}`),
  runs: (id: number, page = 0, size = 25) => api<Page<ScheduleRun>>(`/schedules/${id}/runs${qs({ page, size })}`),
  create: (input: PaymentScheduleInput) => api<PaymentSchedule>("/schedules", { method: "POST", body: input }),
  preview: (rule: ScheduleRule, maxOccurrences?: number) =>
    api<SchedulePreview>("/schedules/preview", { method: "POST", body: { rule, maxOccurrences } }),
  pause: (id: number, reason?: string) => api<PaymentSchedule>(`/schedules/${id}/pause`, { method: "POST", body: { reason } }),
  resume: (id: number) => api<PaymentSchedule>(`/schedules/${id}/resume`, { method: "POST" }),
  cancel: (id: number) => api<PaymentSchedule>(`/schedules/${id}/cancel`, { method: "POST" }),
  runNow: (id: number) => api<ScheduleRun>(`/schedules/${id}/run-now`, { method: "POST" }),
};
