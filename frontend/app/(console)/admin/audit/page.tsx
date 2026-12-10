"use client";

import { useState } from "react";
import { useMutation, useQuery } from "@tanstack/react-query";
import { useTranslations } from "next-intl";
import { Ban, CheckCircle2, ChevronLeft, ChevronRight, FileClock, Link2, Lock, ShieldAlert, ShieldCheck, XCircle } from "lucide-react";
import {
  Badge, Button, Card, CardBody, CardHeader, Empty, ErrorNote, Label, PageHeader, Select, Skeleton, type Tone,
} from "@/components/ui/primitives";
import { auditApi } from "@/lib/api/endpoints";
import { errorMessage } from "@/lib/api/client";
import { usePermission } from "@/lib/auth/session";
import { formatDateTime, formatNumber, humanize, timeAgo } from "@/lib/utils";
import type { AuditEntry, ChainVerification } from "@/types/api";

/** Filterable actions (backend com.payops.audit.domain.AuditAction), most useful first. */
const ACTIONS = [
  "LOGIN_SUCCESS", "LOGIN_FAILED", "LOGIN_BLOCKED", "ACCOUNT_LOCKED", "MFA_ENABLED", "MFA_DISABLED", "MFA_RESET",
  "PASSWORD_CHANGED", "PASSWORD_RESET", "SESSION_REVOKED", "TOKEN_REUSE_DETECTED", "USER_INVITED", "USER_CREATED",
  "USER_ROLE_CHANGED", "USER_DISABLED", "USER_ENABLED", "PAYMENT_STATUS_CHANGED", "INCIDENT_STATUS_CHANGED",
  "AI_INVESTIGATION", "AI_COPILOT_QUERY", "PREFERENCES_UPDATED", "ORGANIZATION_SETTINGS_UPDATED", "SUBSCRIPTION_CHANGED",
  "PLAN_LIMIT_REACHED", "BILLING_STATEMENT_EXPORTED", "DATA_EXPORTED",
] as const;
const PAGE_SIZE = 50;

function actionTone(action: string): Tone {
  if (/FAILED|LOCKED|BLOCKED|REUSE|DENIED|DISABLED|REVOKED|LIMIT_REACHED/.test(action)) return "red";
  if (action.startsWith("AI_")) return "blue";
  if (/MFA|PASSWORD|ROLE|USER_/.test(action)) return "amber";
  if (action.includes("SUCCESS")) return "green";
  return "ink";
}

function outcomeTone(outcome: string): Tone {
  const o = outcome.toUpperCase();
  if (o === "SUCCESS" || o === "ALLOWED" || o === "OK") return "green";
  if (o === "FAILURE" || o === "FAILED" || o === "DENIED" || o === "ERROR") return "red";
  return "gray";
}

function OutcomeIcon({ outcome }: { outcome: string }) {
  const o = outcome.toUpperCase();
  if (o === "SUCCESS") return <CheckCircle2 className="h-3 w-3" aria-hidden />;
  if (o === "DENIED") return <Ban className="h-3 w-3" aria-hidden />;
  return <XCircle className="h-3 w-3" aria-hidden />;
}

/** Translated label from admin.audit.<group>.<VALUE>, falling back to the humanised value. */
function useAuditLabel() {
  const t = useTranslations("admin.audit");
  return (group: "actions" | "outcomes" | "resourceTypes", value: string) =>
    t.has(`${group}.${value}`) ? t(`${group}.${value}`) : humanize(value);
}

function Details({ details }: { details: Record<string, string> }) {
  const t = useTranslations("admin.audit.table");
  const entries = Object.entries(details ?? {});
  if (entries.length === 0) return <span className="text-muted/50"><span aria-hidden>—</span><span className="sr-only">{t("noDetails")}</span></span>;
  return (
    <div className="flex max-w-xs flex-wrap gap-1" dir="ltr">
      {entries.map(([k, v]) => (
        <span key={k} className="ltr-nums max-w-full truncate rounded bg-surface-2 px-1.5 py-0.5 font-mono text-[10px]" title={`${k}=${v}`}>
          <span className="text-muted">{k}=</span>{v}
        </span>
      ))}
    </div>
  );
}

function AnchorText({ result }: { result: ChainVerification }) {
  const t = useTranslations("admin.audit.anchor");
  const entry = result.anchoredEntryId !== undefined && result.anchoredEntryId !== null ? `#${result.anchoredEntryId}` : t("latest");
  const key = ["VERIFIED", "MISMATCH", "NOT_REACHED", "NONE_YET", "UNAVAILABLE"].includes(result.anchor as string)
    ? (result.anchor as string)
    : "NOT_CONFIGURED";
  return <p className="mt-1 text-sm text-muted">{t(key, { entry })}</p>;
}

function AuditTrail() {
  const t = useTranslations("admin");
  const tc = useTranslations("common");
  const label = useAuditLabel();
  const [action, setAction] = useState("");
  const [page, setPage] = useState(0);

  const audit = useQuery({
    queryKey: ["audit", action, page],
    queryFn: () => auditApi.list(action || undefined, page, PAGE_SIZE),
    placeholderData: (prev) => prev,
  });
  const verify = useMutation({ mutationFn: auditApi.verify });
  const data = audit.data;
  const result = verify.data;
  const th = "px-3 py-2 text-start font-medium";

  return (
    <>
      <PageHeader
        title={t("audit.title")}
        subtitle={t("audit.subtitle")}
        actions={
          <Button variant="outline" onClick={() => verify.mutate()} loading={verify.isPending}>
            <ShieldCheck className="h-4 w-4" aria-hidden /> {t("audit.verify")}
          </Button>
        }
      />

      <div className="space-y-6">
        {(result || verify.isError) && (
          <div aria-live="polite">
            {verify.isError ? (
              <ErrorNote message={errorMessage(verify.error)} />
            ) : result?.intact ? (
              <div className="flex items-start gap-3 rounded-2xl border border-jade-500/40 bg-jade-500/10 p-4">
                <ShieldCheck className="mt-0.5 h-5 w-5 shrink-0 text-jade-400" aria-hidden />
                <div>
                  <p className="font-display font-semibold text-jade-400">{t("audit.intact.title")}</p>
                  <p className="text-sm text-muted">{t("audit.intact.body", { count: formatNumber(result.entriesChecked) })}</p>
                  <AnchorText result={result} />
                </div>
              </div>
            ) : result ? (
              <div role="alert" className="flex items-start gap-3 rounded-2xl border border-danger/40 bg-danger/10 p-4">
                <ShieldAlert className="mt-0.5 h-5 w-5 shrink-0 text-danger" aria-hidden />
                <div>
                  <p className="font-display font-semibold text-danger">{t("audit.broken.title")}</p>
                  <p className="text-sm text-muted">
                    {t("audit.broken.checked", { count: formatNumber(result.entriesChecked) })}
                    {result.firstBrokenEntryId !== undefined && (
                      <>{" "}{t("audit.broken.firstMismatch", { id: `#${result.firstBrokenEntryId}` })}</>
                    )}
                    {" "}{t("audit.broken.escalate")}
                  </p>
                  <AnchorText result={result} />
                </div>
              </div>
            ) : null}
          </div>
        )}

        <Card>
          <CardHeader
            title={t("audit.events")}
            subtitle={data ? t("audit.count", { count: data.totalItems }) : tc("states.loading")}
            icon={<FileClock className="h-4 w-4" />}
            actions={
              <div className="flex items-center gap-2">
                <Label htmlFor="audit-action" className="mb-0 hidden sm:block">{t("audit.filterAction")}</Label>
                <Select
                  id="audit-action"
                  aria-label={t("audit.filterAction")}
                  className="h-9 text-xs"
                  value={action}
                  onChange={(e) => { setAction(e.target.value); setPage(0); }}
                >
                  <option value="">{t("audit.allActions")}</option>
                  {ACTIONS.map((a) => <option key={a} value={a}>{label("actions", a)}</option>)}
                </Select>
              </div>
            }
          />
          <CardBody className="space-y-3">
            <ErrorNote message={audit.isError ? errorMessage(audit.error) : null} />
            <div className="overflow-x-auto">
              <table className="w-full min-w-[1000px] text-sm">
                <caption className="sr-only">{t("audit.table.caption")}</caption>
                <thead>
                  <tr className="border-b border-border text-start text-xs uppercase tracking-wider text-muted">
                    <th scope="col" className="py-2 pe-3 text-start font-medium">{t("audit.table.time")}</th>
                    <th scope="col" className={th}>{t("audit.table.actor")}</th>
                    <th scope="col" className={th}>{t("audit.table.action")}</th>
                    <th scope="col" className={th}>{t("audit.table.resource")}</th>
                    <th scope="col" className={th}>{t("audit.table.outcome")}</th>
                    <th scope="col" className={th}>{t("audit.table.ip")}</th>
                    <th scope="col" className={th}>{t("audit.table.details")}</th>
                    <th scope="col" className="py-2 ps-3 text-start font-medium">{t("audit.table.hash")}</th>
                  </tr>
                </thead>
                <tbody>
                  {audit.isLoading && Array.from({ length: 8 }).map((_, i) => (
                    <tr key={i} className="border-b border-border/60"><td colSpan={8} className="py-2.5"><Skeleton className="h-7" /></td></tr>
                  ))}
                  {data?.items.map((e: AuditEntry) => (
                    <tr key={e.id} className="border-b border-border/60 align-top hover:bg-surface-2/40">
                      <td className="whitespace-nowrap py-2.5 pe-3">
                        <p className="text-xs">{formatDateTime(e.occurredAt)}</p>
                        <p className="text-[10px] text-muted">{timeAgo(e.occurredAt)}</p>
                      </td>
                      <td className="max-w-[180px] truncate px-3 py-2.5 text-xs" title={e.actor}>
                        {e.actor ? <span dir="ltr">{e.actor}</span> : <span className="text-muted">{t("audit.system")}</span>}
                      </td>
                      <td className="px-3 py-2.5">
                        <Badge tone={actionTone(e.action)}><span title={e.action}>{label("actions", e.action)}</span></Badge>
                      </td>
                      <td className="px-3 py-2.5 text-xs">
                        {e.resourceType ? (
                          <>
                            <span className="text-muted">{label("resourceTypes", e.resourceType)}</span>
                            {e.resourceId && <span dir="ltr" className="block max-w-[160px] truncate text-start font-mono text-[11px]" title={e.resourceId}>{e.resourceId}</span>}
                          </>
                        ) : <span className="text-muted/50" aria-hidden>—</span>}
                      </td>
                      <td className="px-3 py-2.5">
                        <Badge tone={outcomeTone(e.outcome)}><OutcomeIcon outcome={e.outcome} />{label("outcomes", e.outcome)}</Badge>
                      </td>
                      <td className="whitespace-nowrap px-3 py-2.5 font-mono text-[11px] text-muted"><span dir="ltr">{e.ipAddress ?? "—"}</span></td>
                      <td className="px-3 py-2.5"><Details details={e.details} /></td>
                      <td className="py-2.5 ps-3">
                        <span dir="ltr" className="inline-flex items-center gap-1 font-mono text-[11px] text-muted" title={e.hash}>
                          <Link2 className="h-3 w-3" aria-hidden />{e.hash.slice(0, 10)}…
                        </span>
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
            {data && data.items.length === 0 && (
              <Empty
                icon={<FileClock className="h-8 w-8" />}
                title={t("audit.empty.title")}
                hint={action ? t("audit.empty.filtered", { action: label("actions", action) }) : t("audit.empty.hint")}
              />
            )}
            {data && data.totalPages > 1 && (
              <div className="flex items-center justify-between pt-2 text-xs text-muted">
                <span>{t("pagination.page", { page: formatNumber(data.page + 1), pages: formatNumber(data.totalPages) })}</span>
                <div className="flex gap-2">
                  <Button variant="secondary" size="sm" disabled={page === 0 || audit.isFetching} onClick={() => setPage((p) => p - 1)} aria-label={t("pagination.previous")}><ChevronLeft className="h-4 w-4 rtl:rotate-180" aria-hidden /></Button>
                  <Button variant="secondary" size="sm" disabled={page + 1 >= data.totalPages || audit.isFetching} onClick={() => setPage((p) => p + 1)} aria-label={t("pagination.next")}><ChevronRight className="h-4 w-4 rtl:rotate-180" aria-hidden /></Button>
                </div>
              </div>
            )}
          </CardBody>
        </Card>
      </div>
    </>
  );
}

export default function AuditPage() {
  const t = useTranslations("admin.restricted");
  const allowed = usePermission("AUDIT_READ");
  if (!allowed) {
    return (
      <Card>
        <Empty icon={<Lock className="h-8 w-8" />} title={t("title")} hint={t("audit")} />
      </Card>
    );
  }
  return <AuditTrail />;
}
