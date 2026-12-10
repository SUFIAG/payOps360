"use client";

import { useState } from "react";
import Link from "next/link";
import { useParams } from "next/navigation";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useTranslations } from "next-intl";
import { ArrowLeft, CalendarClock, FileText, Gavel } from "lucide-react";
import { errorMessage } from "@/lib/api/client";
import { disputesApi } from "@/lib/api/refunds";
import { usePermission } from "@/lib/auth/session";
import { notify } from "@/lib/toast";
import { formatDateTime, formatMoney } from "@/lib/utils";
import {
  Button, Card, CardBody, CardHeader, ErrorNote, Label, Skeleton, Textarea,
} from "@/components/ui/primitives";
import { confirmAction } from "@/components/ui/confirm";
import {
  DisputeStatusBadge, DueBy, MAX_EVIDENCE_NOTE, PaymentLink, isOpenDispute, useCaseError,
} from "@/components/refunds/refund-ui";
import type { Dispute, DisputeOutcome } from "@/types/api";

const OUTCOMES: DisputeOutcome[] = ["WON", "LOST", "ACCEPTED"];

export default function DisputeDetailPage() {
  const params = useParams<{ id: string }>();
  const id = Number(params.id);
  const t = useTranslations("disputes.detail");
  const dispute = useQuery({
    queryKey: ["disputes", "detail", id],
    queryFn: () => disputesApi.get(id),
    enabled: Number.isInteger(id) && id > 0,
  });

  return (
    <div className="space-y-5">
      <Link href="/disputes" className="inline-flex items-center gap-1.5 text-sm text-muted hover:text-foreground">
        <ArrowLeft className="h-4 w-4 rtl:rotate-180" aria-hidden /> {t("back")}
      </Link>
      {!(Number.isInteger(id) && id > 0) && <ErrorNote message={t("invalidId")} />}
      {dispute.isLoading && <Skeleton className="h-64 w-full" />}
      {dispute.isError && <ErrorNote message={errorMessage(dispute.error)} />}
      {dispute.data && <DisputeView dispute={dispute.data} />}
    </div>
  );
}

function DisputeView({ dispute: d }: { dispute: Dispute }) {
  const t = useTranslations("disputes.detail");
  const canManage = usePermission("DISPUTE_MANAGE");
  const open = isOpenDispute(d.status);
  const openedBy = !d.openedBy ? "—" : d.openedBy === "provider" ? t("provider") : t("user", { id: d.openedBy });
  return (
    <>
      <Card>
        <CardBody className="space-y-5">
          <div>
            <p className="text-xs text-muted">{t("heading", { id: d.id })}</p>
            <div className="mt-1 flex flex-wrap items-center gap-3">
              <h1 className="font-display text-3xl font-semibold tracking-tight tabular-nums">
                <span className="ltr-nums">{formatMoney(d.amount, d.currency)}</span>
              </h1>
              <DisputeStatusBadge status={d.status} />
            </div>
          </div>
          <dl className="grid grid-cols-2 gap-4 sm:grid-cols-3 lg:grid-cols-5">
            <Fact label={t("payment")} value={<PaymentLink reference={d.paymentReference} />} />
            <Fact label={t("reasonCode")} value={<span className="font-mono text-xs" dir="ltr">{d.reasonCode}</span>} />
            <Fact label={t("dueBy")} value={<DueBy dispute={d} />} />
            <Fact label={t("openedBy")} value={openedBy} />
            <Fact label={t("external")} value={d.externalDisputeId ? <span className="font-mono text-xs" dir="ltr">{d.externalDisputeId}</span> : "—"} />
          </dl>
        </CardBody>
      </Card>

      <div className="grid gap-5 lg:grid-cols-3">
        <div className="space-y-5 lg:col-span-2">
          <Card>
            <CardHeader title={t("evidence")} icon={<FileText className="h-4 w-4" aria-hidden />} />
            <CardBody className="space-y-4">
              {d.evidenceNote ? (
                <p className="whitespace-pre-wrap text-sm">{d.evidenceNote}</p>
              ) : (
                <p className="text-sm text-muted">{t("noEvidence")}</p>
              )}
              {canManage && open && <EvidenceForm dispute={d} />}
            </CardBody>
          </Card>
          {canManage && open && <ResolveCard dispute={d} />}
          {d.resolutionNote && (
            <Card>
              <CardHeader title={t("resolution")} icon={<Gavel className="h-4 w-4" aria-hidden />} />
              <CardBody><p className="whitespace-pre-wrap text-sm">{d.resolutionNote}</p></CardBody>
            </Card>
          )}
        </div>
        <Card className="h-fit">
          <CardHeader title={t("timeline")} icon={<CalendarClock className="h-4 w-4" aria-hidden />} />
          <CardBody>
            <dl className="space-y-3">
              <Fact label={t("created")} value={formatDateTime(d.createdAt)} />
              <Fact label={t("dueBy")} value={d.dueBy ? formatDateTime(d.dueBy) : "—"} />
              <Fact label={t("updated")} value={formatDateTime(d.updatedAt)} />
              <Fact label={t("resolved")} value={d.resolvedAt ? formatDateTime(d.resolvedAt) : "—"} />
            </dl>
          </CardBody>
        </Card>
      </div>
    </>
  );
}

function Fact({ label, value }: { label: string; value: React.ReactNode }) {
  return (
    <div>
      <dt className="text-[11px] uppercase tracking-wider text-muted">{label}</dt>
      <dd className="mt-1 text-sm">{value}</dd>
    </div>
  );
}

function useInvalidateDispute(d: Dispute) {
  const qc = useQueryClient();
  return () => {
    qc.invalidateQueries({ queryKey: ["disputes"] });
    qc.invalidateQueries({ queryKey: ["payments", "detail", d.paymentReference] });
  };
}

function EvidenceForm({ dispute }: { dispute: Dispute }) {
  const t = useTranslations("disputes.evidence");
  const message = useCaseError("disputes");
  const invalidate = useInvalidateDispute(dispute);
  const [note, setNote] = useState(dispute.evidenceNote ?? "");
  const submit = useMutation({
    mutationFn: () => disputesApi.submitEvidence(dispute.id, note.trim()),
    onSuccess: () => {
      invalidate();
      notify.success(t("submitted"));
    },
  });
  return (
    <form
      className="space-y-2 border-t border-border pt-4"
      onSubmit={(e) => {
        e.preventDefault();
        submit.mutate();
      }}
    >
      <Label htmlFor="evidence-note">{t("label")}</Label>
      <Textarea
        id="evidence-note"
        rows={6}
        maxLength={MAX_EVIDENCE_NOTE}
        value={note}
        onChange={(e) => setNote(e.target.value)}
        placeholder={t("placeholder")}
        aria-describedby="evidence-count"
      />
      <div className="flex flex-wrap items-center justify-between gap-2">
        <span id="evidence-count" className="text-xs text-muted ltr-nums">{t("counter", { count: note.length, max: MAX_EVIDENCE_NOTE })}</span>
        <Button type="submit" loading={submit.isPending} disabled={!note.trim()}>{t("submit")}</Button>
      </div>
      <ErrorNote message={submit.isError ? message(submit.error) : null} />
    </form>
  );
}

function ResolveCard({ dispute }: { dispute: Dispute }) {
  const t = useTranslations("disputes.resolve");
  const ts = useTranslations("disputes.status");
  const message = useCaseError("disputes");
  const invalidate = useInvalidateDispute(dispute);
  const resolve = useMutation({
    mutationFn: (outcome: DisputeOutcome) => disputesApi.resolve(dispute.id, outcome),
    onSuccess: (d) => {
      invalidate();
      notify.success(t("resolved", { outcome: ts(d.status) }));
    },
  });
  const ask = async (outcome: DisputeOutcome) => {
    const loss = outcome !== "WON";
    const ok = await confirmAction({
      title: t("confirmTitle", { outcome: ts(outcome) }),
      description: loss ? t("lossDescription", { reference: dispute.paymentReference }) : t("wonDescription"),
      confirmLabel: t("confirm", { outcome: ts(outcome) }),
      tone: loss ? "danger" : "default",
    });
    if (ok) resolve.mutate(outcome);
  };
  return (
    <Card>
      <CardHeader title={t("title")} subtitle={t("subtitle")} icon={<Gavel className="h-4 w-4" aria-hidden />} />
      <CardBody className="space-y-3">
        <div className="flex flex-wrap gap-2">
          {OUTCOMES.map((o) => (
            <Button
              key={o}
              variant={o === "WON" ? "primary" : "secondary"}
              onClick={() => ask(o)}
              loading={resolve.isPending && resolve.variables === o}
              disabled={resolve.isPending}
            >
              {t(`as.${o}`)}
            </Button>
          ))}
        </div>
        <p className="text-xs text-muted">{t("chargebackNote")}</p>
        <ErrorNote message={resolve.isError ? message(resolve.error) : null} />
      </CardBody>
    </Card>
  );
}
