"use client";

import { useState } from "react";
import Link from "next/link";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useTranslations } from "next-intl";
import { Download, ExternalLink, Plus } from "lucide-react";
import { errorMessage } from "@/lib/api/client";
import { opsApi, STATUS_COMPONENTS, type ComponentStatus, type StatusIncident } from "@/lib/api/phase5";
import { notify } from "@/lib/toast";
import { formatDateTime } from "@/lib/utils";
import { Button, Card, CardBody, CardHeader, ErrorNote, Input, PageHeader, Select, Textarea } from "@/components/ui/primitives";
import { Dialog, DialogContent } from "@/components/ui/dialog";
import { DataTable, EnumBadge, Field, useEnumLabel } from "@/components/phase5/ui";

const IMPACTS: ComponentStatus[] = ["DEGRADED", "PARTIAL_OUTAGE", "MAJOR_OUTAGE"];
const NEXT_STATES: Record<string, string[]> = {
  INCIDENT: ["INVESTIGATING", "IDENTIFIED", "MONITORING"],
  MAINTENANCE: ["SCHEDULED", "IN_PROGRESS"],
};

export default function OperationsPage() {
  const t = useTranslations("ops");
  const caps = useQuery({ queryKey: ["ops", "caps"], queryFn: opsApi.capabilities });
  const [exporting, setExporting] = useState(false);
  return (
    <div className="space-y-5">
      <PageHeader title={t("title")} subtitle={t("subtitle")} actions={
        <div className="flex gap-2">
          <Button variant="secondary" asChild><Link href="/status" target="_blank"><ExternalLink className="h-4 w-4" aria-hidden /> {t("publicPage")}</Link></Button>
          {caps.data?.evidenceExport && (
            <Button variant="outline" loading={exporting} onClick={async () => { setExporting(true); try { await opsApi.evidence(); } catch (e) { notify.error(e); } finally { setExporting(false); } }}>
              <Download className="h-4 w-4" aria-hidden /> {t("evidence")}
            </Button>
          )}
        </div>
      } />
      <ErrorNote message={caps.isError ? errorMessage(caps.error) : null} />
      <Card><CardBody className="text-sm text-muted">{t("evidenceHint")}</CardBody></Card>
      {caps.data?.statusManagement ? <><Components /><Incidents /></> : caps.data && <Card><CardBody className="text-sm">{t("notOperator")}</CardBody></Card>}
    </div>
  );
}

function Components() {
  const t = useTranslations("ops");
  const label = useEnumLabel("ops");
  const qc = useQueryClient();
  const comps = useQuery({ queryKey: ["ops", "components"], queryFn: opsApi.components, refetchInterval: 30_000 });
  const setO = useMutation({
    mutationFn: ({ id, status }: { id: string; status: ComponentStatus }) => opsApi.setOverride(id, { status, reasonEn: t("overrideReason") }),
    onSuccess: () => qc.invalidateQueries({ queryKey: ["ops"] }), onError: (e) => notify.error(e),
  });
  const clear = useMutation({ mutationFn: opsApi.clearOverride, onSuccess: () => qc.invalidateQueries({ queryKey: ["ops"] }), onError: (e) => notify.error(e) });
  return (
    <Card className="overflow-hidden">
      <CardHeader title={t("components")} subtitle={t("componentsHint")} />
      <DataTable caption={t("components")} loading={comps.isPending} rows={comps.data} rowKey={(c) => c.id} emptyTitle="—" columns={[
        { key: "n", header: t("component"), cell: (c) => label(c.id) },
        { key: "s", header: t("status"), cell: (c) => <EnumBadge ns="ops" value={c.status} /> },
        { key: "p", header: t("probe"), cell: (c) => <span className="text-xs text-muted">{label(c.probeStatus)} {c.probeDetail ?? ""}</span> },
        { key: "o", header: t("override"), cell: (c) => (
          <div className="flex items-center gap-2">
            <Select aria-label={t("override")} value={c.override?.status ?? ""} onChange={(e) => (e.target.value ? setO.mutate({ id: c.id, status: e.target.value as ComponentStatus }) : clear.mutate(c.id))}>
              <option value="">{t("noOverride")}</option>
              {(["OPERATIONAL", ...IMPACTS] as ComponentStatus[]).map((s) => <option key={s} value={s}>{label(s)}</option>)}
            </Select>
          </div>
        ) },
      ]} />
    </Card>
  );
}

function Incidents() {
  const t = useTranslations("ops");
  const label = useEnumLabel("ops");
  const list = useQuery({ queryKey: ["ops", "incidents"], queryFn: opsApi.incidents });
  const [open, setOpen] = useState(false);
  const [updating, setUpdating] = useState<StatusIncident | null>(null);
  return (
    <Card className="overflow-hidden">
      <CardHeader title={t("incidents")} actions={<Button size="sm" onClick={() => setOpen(true)}><Plus className="h-4 w-4" aria-hidden /> {t("newIncident")}</Button>} />
      <DataTable<StatusIncident> caption={t("incidents")} loading={list.isPending} rows={list.data} rowKey={(i) => i.id} emptyTitle={t("noIncidents")} columns={[
        { key: "k", header: t("kind"), cell: (i) => label(i.kind) },
        { key: "t", header: t("titleCol"), cell: (i) => <>{i.titleEn}{i.titleAr && <span className="block text-xs text-muted" dir="rtl">{i.titleAr}</span>}</> },
        { key: "s", header: t("state"), cell: (i) => <EnumBadge ns="ops" value={i.state} /> },
        { key: "i", header: t("impact"), cell: (i) => <EnumBadge ns="ops" value={i.impact} /> },
        { key: "c", header: t("components"), cell: (i) => <span className="text-xs">{i.components.map(label).join(", ")}</span> },
        { key: "u", header: t("updated"), cell: (i) => formatDateTime(i.updatedAt) },
        { key: "x", header: "", end: true, cell: (i) => (i.resolvedAt ? null : <Button size="sm" variant="secondary" onClick={() => setUpdating(i)}>{t("postUpdate")}</Button>) },
      ]} />
      {open && <CreateDialog onClose={() => setOpen(false)} />}
      {updating && <UpdateDialog incident={updating} onClose={() => setUpdating(null)} />}
    </Card>
  );
}

function CreateDialog({ onClose }: { onClose: () => void }) {
  const t = useTranslations("ops");
  const label = useEnumLabel("ops");
  const qc = useQueryClient();
  const [f, setF] = useState({ kind: "INCIDENT", titleEn: "", titleAr: "", impact: "DEGRADED" as ComponentStatus, components: ["API"] as string[], scheduledStart: "", scheduledEnd: "", messageEn: "", messageAr: "" });
  const create = useMutation({
    mutationFn: () => opsApi.create({
      ...f, titleAr: f.titleAr || undefined, messageAr: f.messageAr || undefined,
      scheduledStart: f.kind === "MAINTENANCE" && f.scheduledStart ? new Date(f.scheduledStart).toISOString() : undefined,
      scheduledEnd: f.kind === "MAINTENANCE" && f.scheduledEnd ? new Date(f.scheduledEnd).toISOString() : undefined,
    }),
    onSuccess: () => { notify.success(t("published")); qc.invalidateQueries({ queryKey: ["ops"] }); onClose(); },
    onError: (e) => notify.error(e),
  });
  const set = (k: keyof typeof f) => (e: React.ChangeEvent<HTMLInputElement | HTMLSelectElement | HTMLTextAreaElement>) => setF({ ...f, [k]: e.target.value });
  return (
    <Dialog open onOpenChange={(o) => !o && onClose()}>
      <DialogContent title={t("newIncident")} description={t("newHint")}>
        <form className="grid gap-3 sm:grid-cols-2" onSubmit={(e) => { e.preventDefault(); create.mutate(); }}>
          <Field label={t("kind")} htmlFor="o-k"><Select id="o-k" value={f.kind} onChange={set("kind")}><option value="INCIDENT">{label("INCIDENT")}</option><option value="MAINTENANCE">{label("MAINTENANCE")}</option></Select></Field>
          <Field label={t("impact")} htmlFor="o-i"><Select id="o-i" value={f.impact} onChange={set("impact")}>{IMPACTS.map((s) => <option key={s} value={s}>{label(s)}</option>)}</Select></Field>
          <Field label={t("titleEn")} htmlFor="o-te"><Input id="o-te" required maxLength={200} value={f.titleEn} onChange={set("titleEn")} /></Field>
          <Field label={t("titleAr")} htmlFor="o-ta"><Input id="o-ta" dir="rtl" maxLength={200} value={f.titleAr} onChange={set("titleAr")} /></Field>
          {f.kind === "MAINTENANCE" && <>
            <Field label={t("start")} htmlFor="o-s"><Input id="o-s" type="datetime-local" required value={f.scheduledStart} onChange={set("scheduledStart")} /></Field>
            <Field label={t("end")} htmlFor="o-e"><Input id="o-e" type="datetime-local" required value={f.scheduledEnd} onChange={set("scheduledEnd")} /></Field>
          </>}
          <fieldset className="sm:col-span-2"><legend className="mb-1 text-sm font-medium">{t("components")}</legend>
            <div className="flex flex-wrap gap-3 text-sm">{STATUS_COMPONENTS.map((c) => (
              <label key={c} className="flex items-center gap-1.5"><input type="checkbox" checked={f.components.includes(c)} onChange={(e) => setF({ ...f, components: e.target.checked ? [...f.components, c] : f.components.filter((x) => x !== c) })} /> {label(c)}</label>
            ))}</div>
          </fieldset>
          <Field label={t("messageEn")} htmlFor="o-me"><Textarea id="o-me" required rows={3} maxLength={4000} value={f.messageEn} onChange={set("messageEn")} /></Field>
          <Field label={t("messageAr")} htmlFor="o-ma"><Textarea id="o-ma" dir="rtl" rows={3} maxLength={4000} value={f.messageAr} onChange={set("messageAr")} /></Field>
          <div className="flex justify-end sm:col-span-2"><Button type="submit" loading={create.isPending}>{t("publish")}</Button></div>
        </form>
      </DialogContent>
    </Dialog>
  );
}

function UpdateDialog({ incident, onClose }: { incident: StatusIncident; onClose: () => void }) {
  const t = useTranslations("ops");
  const label = useEnumLabel("ops");
  const qc = useQueryClient();
  const [state, setState] = useState(incident.state);
  const [messageEn, setEn] = useState("");
  const [messageAr, setAr] = useState("");
  const done = () => { notify.success(t("published")); qc.invalidateQueries({ queryKey: ["ops"] }); onClose(); };
  const post = useMutation({ mutationFn: () => opsApi.update(incident.id, { state, messageEn, messageAr: messageAr || undefined }), onSuccess: done, onError: (e) => notify.error(e) });
  const resolve = useMutation({ mutationFn: () => opsApi.resolve(incident.id, { messageEn, messageAr: messageAr || undefined }), onSuccess: done, onError: (e) => notify.error(e) });
  return (
    <Dialog open onOpenChange={(o) => !o && onClose()}>
      <DialogContent title={incident.titleEn} description={t("updateHint")}>
        <div className="space-y-3">
          <Field label={t("state")} htmlFor="u-s"><Select id="u-s" value={state} onChange={(e) => setState(e.target.value)}>{NEXT_STATES[incident.kind].map((s) => <option key={s} value={s}>{label(s)}</option>)}</Select></Field>
          <Field label={t("messageEn")} htmlFor="u-en"><Textarea id="u-en" rows={3} maxLength={4000} value={messageEn} onChange={(e) => setEn(e.target.value)} /></Field>
          <Field label={t("messageAr")} htmlFor="u-ar"><Textarea id="u-ar" dir="rtl" rows={3} maxLength={4000} value={messageAr} onChange={(e) => setAr(e.target.value)} /></Field>
          <ol className="max-h-40 space-y-2 overflow-auto text-xs text-muted">{incident.updates.map((u, i) => <li key={i}><strong>{label(u.state)}</strong> · {formatDateTime(u.createdAt)} — {u.bodyEn}</li>)}</ol>
          <div className="flex justify-end gap-2">
            <Button variant="secondary" disabled={!messageEn.trim()} loading={resolve.isPending} onClick={() => resolve.mutate()}>{incident.kind === "MAINTENANCE" ? t("complete") : t("resolve")}</Button>
            <Button disabled={!messageEn.trim()} loading={post.isPending} onClick={() => post.mutate()}>{t("postUpdate")}</Button>
          </div>
        </div>
      </DialogContent>
    </Dialog>
  );
}
