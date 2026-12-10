"use client";

import { use, useState } from "react";
import Link from "next/link";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useTranslations } from "next-intl";
import { StrFilingCard } from "@/components/aml/goaml";
import { ArrowLeft, Download } from "lucide-react";
import { errorMessage } from "@/lib/api/client";
import { amlApi, type AmlCaseStatus } from "@/lib/api/phase5";
import { notify } from "@/lib/toast";
import { formatDateTime, formatMoney } from "@/lib/utils";
import { Button, Card, CardBody, CardHeader, ErrorNote, Input, PageHeader, Skeleton, Textarea } from "@/components/ui/primitives";
import { DataTable, DetailList, EnumBadge, Field, useEnumLabel } from "@/components/phase5/ui";

export default function AmlCasePage({ params }: { params: Promise<{ id: string }> }) {
  const { id: raw } = use(params);
  const id = Number(raw);
  const t = useTranslations("aml");
  const label = useEnumLabel("aml");
  const qc = useQueryClient();
  const detail = useQuery({ queryKey: ["aml", "case", id], queryFn: () => amlApi.get(id), enabled: Number.isFinite(id) });
  const [note, setNote] = useState("");
  const [str, setStr] = useState("");
  const [assignee, setAssignee] = useState("");
  const done = () => { setNote(""); qc.invalidateQueries({ queryKey: ["aml"] }); notify.success(t("detail.saved")); };
  const transition = useMutation({ mutationFn: (s: AmlCaseStatus) => amlApi.transition(id, s, note, detail.data!.amlCase.version), onSuccess: done, onError: (e) => notify.error(e) });
  const report = useMutation({ mutationFn: () => amlApi.report(id, str, note, detail.data!.amlCase.version), onSuccess: done, onError: (e) => notify.error(e) });
  const addNote = useMutation({ mutationFn: () => amlApi.note(id, note), onSuccess: done, onError: (e) => notify.error(e) });
  const assign = useMutation({ mutationFn: () => amlApi.assign(id, assignee || null), onSuccess: done, onError: (e) => notify.error(e) });

  if (!Number.isFinite(id)) return <ErrorNote message={t("detail.invalid")} />;
  const d = detail.data;
  const c = d?.amlCase;
  return (
    <div className="space-y-5">
      <Link href="/aml" className="inline-flex items-center gap-1 text-sm text-muted hover:text-foreground"><ArrowLeft className="h-4 w-4 rtl:rotate-180" aria-hidden /> {t("detail.back")}</Link>
      <ErrorNote message={detail.isError ? errorMessage(detail.error) : null} />
      {!d || !c ? <Skeleton className="h-40 w-full" /> : (
        <>
          <PageHeader title={`${t("detail.heading")} ${c.reference}`} subtitle={c.customerRef} actions={
            <div className="flex gap-2">
              <Button variant="outline" onClick={() => amlApi.str(id, "XML").catch((e) => notify.error(e))}><Download className="h-4 w-4" aria-hidden /> STR XML</Button>
              <Button variant="ghost" onClick={() => amlApi.str(id, "CSV").catch((e) => notify.error(e))}>CSV</Button>
            </div>
          } />
          <Card><CardBody>
            <DetailList items={[
              [t("cases.status"), <EnumBadge key="s" ns="aml" value={c.status} />],
              [t("cases.severity"), <EnumBadge key="v" ns="aml" value={c.severity} />],
              [t("cases.assignee"), c.assigneeEmail],
              [t("cases.due"), c.slaDueAt ? formatDateTime(c.slaDueAt) + (d.overdue ? ` · ${t("cases.overdue")}` : "") : "—"],
              [t("detail.str"), c.strReference ? `${c.strReference} · ${formatDateTime(c.strFiledAt)}` : "—"],
              [t("detail.escalatedBy"), c.escalatedByEmail],
            ]} />
          </CardBody></Card>
          <StrFilingCard caseId={id} escalated={c.status === "ESCALATED"} />
          <Card>
            <CardHeader title={t("detail.actions")} subtitle={t("detail.fourEyes")} />
            <CardBody className="space-y-4">
              <Field label={t("detail.note")} htmlFor="aml-note"><Textarea id="aml-note" rows={3} maxLength={2000} value={note} onChange={(e) => setNote(e.target.value)} /></Field>
              <div className="flex flex-wrap gap-2">
                {d.allowedTransitions.filter((s) => s !== "REPORTED").map((s) => (
                  <Button key={s} size="sm" variant={s === "CLOSED_FALSE_POSITIVE" ? "secondary" : "primary"} loading={transition.isPending && transition.variables === s} onClick={() => transition.mutate(s)}>{t("detail.moveTo", { status: label(s) })}</Button>
                ))}
                <Button size="sm" variant="ghost" disabled={!note.trim()} onClick={() => addNote.mutate()}>{t("detail.addNote")}</Button>
              </div>
              {d.allowedTransitions.includes("REPORTED") && (
                <div className="flex flex-wrap items-end gap-2">
                  <Field label={t("detail.strReference")} htmlFor="aml-str"><Input id="aml-str" maxLength={100} value={str} onChange={(e) => setStr(e.target.value)} /></Field>
                  <Button size="sm" disabled={!str.trim()} loading={report.isPending} onClick={() => report.mutate()}>{t("detail.fileStr")}</Button>
                </div>
              )}
              <div className="flex flex-wrap items-end gap-2">
                <Field label={t("detail.assignTo")} htmlFor="aml-as"><Input id="aml-as" type="email" placeholder="analyst@company.com" value={assignee} onChange={(e) => setAssignee(e.target.value)} /></Field>
                <Button size="sm" variant="secondary" loading={assign.isPending} onClick={() => assign.mutate()}>{t("detail.assign")}</Button>
              </div>
            </CardBody>
          </Card>
          <Card className="overflow-hidden">
            <CardHeader title={t("detail.alerts")} />
            <DataTable caption={t("detail.alerts")} rows={d.alerts} rowKey={(a) => a.id} emptyTitle="—" columns={[
              { key: "r", header: t("cases.rules"), cell: (a) => label(a.rule) },
              { key: "s", header: t("cases.severity"), cell: (a) => <EnumBadge ns="aml" value={a.severity} /> },
              { key: "p", header: t("detail.payment"), cell: (a) => <Link className="font-mono text-xs text-jade-400" href={`/payments/${a.paymentReference}`} dir="ltr">{a.paymentReference}</Link> },
              { key: "x", header: t("detail.reason"), cell: (a) => a.reason },
              { key: "a", header: "SAR", end: true, cell: (a) => (a.amountSar != null ? formatMoney(a.amountSar, "SAR") : "—") },
              { key: "o", header: t("detail.observed"), cell: (a) => formatDateTime(a.observedAt) },
            ]} />
          </Card>
          <Card className="overflow-hidden">
            <CardHeader title={t("detail.transactions")} />
            <DataTable caption={t("detail.transactions")} rows={d.transactions} rowKey={(x) => x.reference} emptyTitle="—" columns={[
              { key: "r", header: t("detail.payment"), cell: (x) => <span className="font-mono text-xs" dir="ltr">{x.reference}</span> },
              { key: "a", header: t("detail.amount"), end: true, cell: (x) => formatMoney(x.amount, x.currency) },
              { key: "c", header: t("detail.country"), cell: (x) => x.country ?? "—" },
              { key: "s", header: t("cases.status"), cell: (x) => x.status },
              { key: "t", header: t("detail.observed"), cell: (x) => formatDateTime(x.createdAt) },
            ]} />
          </Card>
          <Card>
            <CardHeader title={t("detail.timeline")} />
            <CardBody>
              <ol className="space-y-3 text-sm">
                {d.events.map((e) => (
                  <li key={e.id} className="border-s-2 border-border ps-3">
                    <p className="font-medium">{label(e.type)}{e.toStatus ? ` → ${label(e.toStatus)}` : ""}</p>
                    {e.note && <p className="text-muted">{e.note}</p>}
                    <p className="text-xs text-muted">{e.actorEmail ?? t("detail.system")} · {formatDateTime(e.createdAt)}</p>
                  </li>
                ))}
              </ol>
            </CardBody>
          </Card>
        </>
      )}
    </div>
  );
}
