"use client";

import { useState } from "react";
import Link from "next/link";
import { useTranslations } from "next-intl";
import * as DialogPrimitive from "@radix-ui/react-dialog";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { Sparkles, X } from "lucide-react";
import { reconciliationApi } from "@/lib/api/endpoints";
import { errorMessage } from "@/lib/api/client";
import { usePermission, useSession } from "@/lib/auth/session";
import { notify } from "@/lib/toast";
import { formatDateTime, formatMoney, formatReporting, reportingCurrency, timeAgo } from "@/lib/utils";
import { Badge, Button, ErrorNote, Input, Label, Segmented, Select, Skeleton, Textarea } from "@/components/ui/primitives";
import { useEnumLabel } from "@/components/ui/enum-label";
import { ExceptionStatusBadge, ExceptionTypeBadge, RESOLUTION_REASONS, useAgeLabel, useReconLabel } from "./shared";
import type { ReconExceptionDetails, ResolutionReason } from "@/types/api";

type Action = "assign" | "resolve" | "match" | "writeoff";

/** Side drawer with exception evidence, workflow actions and "Explain with AI". */
export function ExceptionDrawer({ reference, onClose }: { reference: string | null; onClose: () => void }) {
  const t = useTranslations("reconciliation.drawer");
  const details = useQuery({
    queryKey: ["recon", "exception", reference],
    queryFn: () => reconciliationApi.exception(reference as string),
    enabled: !!reference,
  });

  return (
    <DialogPrimitive.Root open={!!reference} onOpenChange={(o) => !o && onClose()}>
      <DialogPrimitive.Portal>
        <DialogPrimitive.Overlay className="fixed inset-0 z-40 bg-ink-950/50 backdrop-blur-[2px] data-[state=open]:animate-in data-[state=open]:fade-in-0" />
        <DialogPrimitive.Content className="fixed inset-y-0 end-0 z-50 flex w-full max-w-lg flex-col border-s border-jade-500/20 bg-[var(--bg)] shadow-2xl data-[state=open]:animate-in data-[state=open]:slide-in-from-right rtl:data-[state=open]:slide-in-from-left">
          <div className="flex items-center justify-between border-b border-border px-5 py-3">
            <div>
              <DialogPrimitive.Title className="font-display font-semibold">{t("title")}</DialogPrimitive.Title>
              <DialogPrimitive.Description className="font-mono text-xs text-muted" dir="ltr">{reference}</DialogPrimitive.Description>
            </div>
            <DialogPrimitive.Close className="cursor-pointer rounded-md p-1.5 text-muted hover:text-foreground" aria-label={t("close")}>
              <X className="h-4 w-4" aria-hidden />
            </DialogPrimitive.Close>
          </div>
          <div className="flex-1 space-y-5 overflow-y-auto px-5 py-4">
            <ErrorNote message={details.isError ? errorMessage(details.error) : null} />
            {details.isPending ? (
              <div className="space-y-3">{Array.from({ length: 6 }, (_, i) => <Skeleton key={i} className="h-10 w-full" />)}</div>
            ) : details.data ? (
              <DrawerBody details={details.data} />
            ) : null}
          </div>
        </DialogPrimitive.Content>
      </DialogPrimitive.Portal>
    </DialogPrimitive.Root>
  );
}

function DrawerBody({ details }: { details: ReconExceptionDetails }) {
  const t = useTranslations("reconciliation.drawer");
  const label = useReconLabel();
  const enumLabel = useEnumLabel();
  const ageLabel = useAgeLabel();
  const { exception: e, line, payment } = details;
  const canManage = usePermission("RECON_MANAGE");
  const canAi = usePermission("AI_USE");
  const closed = e.status === "RESOLVED" || e.status === "WRITTEN_OFF";
  const fee = e.type === "FEE_OVERCHARGE";
  const money = (v: number, c: string) => <span className="ltr-nums">{formatMoney(v, c)}</span>;

  return (
    <>
      <section className="space-y-3">
        <div className="flex flex-wrap items-center gap-2">
          <ExceptionTypeBadge type={e.type} />
          <ExceptionStatusBadge status={e.status} />
          <Badge tone="gray">{e.providerName}</Badge>
        </div>
        <p className="text-sm text-muted">{e.detail ?? label("typeHints", e.type)}</p>
        <dl className="grid grid-cols-2 gap-3 text-sm">
          <Field label={t("amountAtRisk")} value={<span className="font-semibold text-danger">{money(e.amountAtRisk, e.currency)}</span>} />
          <Field label={t("reporting", { currency: reportingCurrency() })} value={<span className="ltr-nums">{formatReporting(e.amountAtRiskUsd)}</span>} />
          {e.expectedAmount !== undefined && <Field label={fee ? t("expectedFee") : t("expected")} value={money(e.expectedAmount, e.currency)} />}
          {e.actualAmount !== undefined && <Field label={fee ? t("chargedFee") : t("settled")} value={money(e.actualAmount, e.currency)} />}
          <Field label={t("age")} value={`${ageLabel(e.ageHours)} · ${timeAgo(e.createdAt)}`} />
          <Field label={t("assignee")} value={e.assignee ? <span dir="ltr">{e.assignee}</span> : t("unassigned")} />
          {e.batchReference && <Field label={t("batch")} value={<span className="font-mono text-xs" dir="ltr">{e.batchReference}</span>} />}
          {e.resolvedBy && <Field label={t("closedBy")} value={<><span dir="ltr">{e.resolvedBy}</span> · {formatDateTime(e.resolvedAt)}</>} />}
        </dl>
        {e.resolutionNote && (
          <div className="rounded-lg border border-border bg-surface-2/50 px-3 py-2 text-sm">
            <p className="text-[11px] uppercase tracking-wider text-muted">{e.resolutionReason ? label("reasons", e.resolutionReason) : t("resolution")}</p>
            <p className="mt-0.5">{e.resolutionNote}</p>
          </div>
        )}
      </section>

      {line && (
        <section>
          <h3 className="mb-2 text-xs font-medium uppercase tracking-wider text-muted">{t("line", { lineNo: line.lineNo })}</h3>
          <dl className="grid grid-cols-2 gap-3 rounded-lg border border-border p-3 text-sm">
            <Field label={t("reference")} value={<span className="font-mono text-xs" dir="ltr">{line.providerReference ?? "—"}</span>} />
            <Field label={t("type")} value={label("lineTypes", line.type)} />
            <Field label={t("amount")} value={money(line.amount, line.currency)} />
            <Field label={t("fee")} value={line.fee !== undefined ? money(line.fee, line.currency) : "—"} />
            <Field label={t("settled")} value={formatDateTime(line.settledAt)} />
            <Field label={t("match")} value={`${label("matchStatuses", line.matchStatus)}${line.matchMethod ? ` · ${label("matchMethods", line.matchMethod)}` : ""}`} />
          </dl>
        </section>
      )}

      {payment && (
        <section>
          <h3 className="mb-2 text-xs font-medium uppercase tracking-wider text-muted">{t("ledgerPayment")}</h3>
          <dl className="grid grid-cols-2 gap-3 rounded-lg border border-border p-3 text-sm">
            <Field label={t("reference")} value={
              <Link href={`/payments/${encodeURIComponent(payment.reference)}`} className="font-mono text-xs text-jade-400 hover:underline" dir="ltr">{payment.reference}</Link>
            } />
            <Field label={t("status")} value={enumLabel("paymentStatus", payment.status)} />
            <Field label={t("amount")} value={money(payment.amount, payment.currency)} />
            <Field label={t("method")} value={enumLabel("method", payment.method)} />
            <Field label={t("created")} value={formatDateTime(payment.createdAt)} />
            <Field label={t("provider")} value={<span dir="ltr">{payment.providerCode ?? "—"}</span>} />
          </dl>
        </section>
      )}

      {canAi && <ExplainPanel reference={e.reference} />}

      {canManage && !closed && <Actions details={details} />}
    </>
  );
}

function Field({ label, value }: { label: string; value: React.ReactNode }) {
  return (
    <div className="min-w-0">
      <dt className="text-[11px] uppercase tracking-wider text-muted">{label}</dt>
      <dd className="mt-0.5 truncate">{value}</dd>
    </div>
  );
}

function ExplainPanel({ reference }: { reference: string }) {
  const t = useTranslations("reconciliation.drawer.ai");
  const label = useReconLabel();
  const explain = useMutation({ mutationFn: () => reconciliationApi.explain(reference), onError: (e) => notify.error(e) });
  return (
    <section className="rounded-xl border border-jade-500/20 bg-jade-500/5 p-4" aria-live="polite">
      <div className="flex items-center justify-between gap-3">
        <h3 className="flex items-center gap-2 text-sm font-medium"><Sparkles className="h-4 w-4 text-brass-400" aria-hidden /> {t("title")}</h3>
        <Button variant="outline" size="sm" onClick={() => explain.mutate()} loading={explain.isPending}>
          {explain.data ? t("again") : t("explain")}
        </Button>
      </div>
      {explain.data && (
        <div className="mt-3 space-y-3 text-sm">
          <div>
            <p className="text-[11px] uppercase tracking-wider text-muted">{t("likelyCause")}</p>
            <p className="mt-0.5">{explain.data.likelyCause}</p>
          </div>
          <div>
            <p className="text-[11px] uppercase tracking-wider text-muted">{t("suggestedAction")}</p>
            <p className="mt-0.5 font-medium">{explain.data.suggestedAction}</p>
          </div>
          {explain.data.checks.length > 0 && (
            <ul className="list-disc space-y-0.5 ps-5 text-muted">{explain.data.checks.map((c) => <li key={c}>{c}</li>)}</ul>
          )}
          <div className="flex gap-2">
            <Badge tone="brass">{explain.data.engine}</Badge>
            <Badge tone="gray">{t("confidence", { level: label("confidence", explain.data.confidence) })}</Badge>
          </div>
        </div>
      )}
    </section>
  );
}

function Actions({ details }: { details: ReconExceptionDetails }) {
  const t = useTranslations("reconciliation.drawer.actions");
  const label = useReconLabel();
  const e = details.exception;
  const qc = useQueryClient();
  const me = useSession((s) => s.user?.email);
  const canMatch = e.type !== "MISSING_IN_SETTLEMENT" && !!details.line;
  const options: { value: Action; label: string }[] = [
    { value: "assign", label: t("assign") },
    { value: "resolve", label: t("resolve") },
    ...(canMatch ? [{ value: "match" as Action, label: t("match") }] : []),
    { value: "writeoff", label: t("writeoff") },
  ];
  const [action, setAction] = useState<Action>("assign");
  const [assignee, setAssignee] = useState(e.assignee ?? "");
  const [reason, setReason] = useState<ResolutionReason>("PROVIDER_CORRECTED");
  const [note, setNote] = useState("");
  const [paymentRef, setPaymentRef] = useState(details.payment?.reference ?? "");

  const run = useMutation({
    mutationFn: () => {
      switch (action) {
        case "assign": return reconciliationApi.assign(e.reference, assignee.trim() || undefined);
        case "resolve": return reconciliationApi.resolve(e.reference, reason, note.trim());
        case "match": return reconciliationApi.match(e.reference, paymentRef.trim(), note.trim() || undefined);
        case "writeoff": return reconciliationApi.writeOff(e.reference, note.trim());
      }
    },
    onSuccess: () => {
      notify.success(t(`done.${action}`));
      setNote("");
      qc.invalidateQueries({ queryKey: ["recon"] });
    },
    onError: (err) => notify.error(err),
  });

  const needsNote = action === "resolve" || action === "writeoff";
  const disabled = (needsNote && !note.trim()) || (action === "match" && !paymentRef.trim());

  return (
    <section className="space-y-3 border-t border-border pt-4">
      <h3 className="text-xs font-medium uppercase tracking-wider text-muted">{t("title")}</h3>
      <Segmented<Action> value={action} options={options} onChange={(a) => { setAction(a); run.reset(); }} />
      <form
        className="space-y-3"
        onSubmit={(ev) => {
          ev.preventDefault();
          if (!disabled) run.mutate();
        }}
      >
        {action === "assign" && (
          <div>
            <Label htmlFor="rex-assignee">{t("assignee")}</Label>
            <div className="flex gap-2">
              <Input id="rex-assignee" type="email" dir="ltr" value={assignee} onChange={(ev) => setAssignee(ev.target.value)} placeholder="ops@company.com" maxLength={320}
                aria-describedby="rex-assignee-hint" />
              {me && <Button type="button" variant="secondary" onClick={() => setAssignee(me)}>{t("me")}</Button>}
            </div>
            <p id="rex-assignee-hint" className="mt-1 text-xs text-muted">{t("assignHint")}</p>
          </div>
        )}
        {action === "resolve" && (
          <div>
            <Label htmlFor="rex-reason">{t("reason")}</Label>
            <Select id="rex-reason" className="w-full" value={reason} onChange={(ev) => setReason(ev.target.value as ResolutionReason)}>
              {RESOLUTION_REASONS.map((r) => <option key={r} value={r}>{label("reasons", r)}</option>)}
            </Select>
          </div>
        )}
        {action === "match" && (
          <div>
            <Label htmlFor="rex-payment">{t("paymentReference")}</Label>
            <Input id="rex-payment" dir="ltr" value={paymentRef} onChange={(ev) => setPaymentRef(ev.target.value)} placeholder="PAY-…" className="font-mono" maxLength={100}
              aria-describedby="rex-payment-hint" required />
            <p id="rex-payment-hint" className="mt-1 text-xs text-muted">{t("matchHint")}</p>
          </div>
        )}
        {action !== "assign" && (
          <div>
            <Label htmlFor="rex-note">{needsNote ? t("noteRequired") : t("note")}</Label>
            <Textarea id="rex-note" rows={3} value={note} onChange={(ev) => setNote(ev.target.value)} maxLength={1000} required={needsNote}
              placeholder={action === "writeoff" ? t("notePlaceholderWriteoff") : t("notePlaceholder")} />
          </div>
        )}
        <div className="flex justify-end">
          <Button type="submit" variant={action === "writeoff" ? "danger" : "primary"} loading={run.isPending} disabled={disabled}>
            {options.find((o) => o.value === action)?.label}
          </Button>
        </div>
      </form>
    </section>
  );
}
