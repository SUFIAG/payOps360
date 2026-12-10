"use client";

import { useState } from "react";
import { keepPreviousData, useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useTranslations } from "next-intl";
import { errorMessage } from "@/lib/api/client";
import { kycApi, type KycProfile, type KycStatus, type PartyType, type ProfileInput, type RiskLevel } from "@/lib/api/kyc";
import { usePermission } from "@/lib/auth/session";
import { notify } from "@/lib/toast";
import { formatDateTime } from "@/lib/utils";
import { Badge, Button, Card, CardHeader, ErrorNote, Input, PageHeader, Select, Textarea } from "@/components/ui/primitives";
import { CasePagination } from "@/components/refunds/refund-ui";
import { DataTable, EnumBadge, useEnumLabel } from "@/components/phase5/ui";

const STATUSES: KycStatus[] = ["PENDING", "VERIFIED", "REJECTED", "EXPIRED"];
const RISKS: RiskLevel[] = ["HIGH", "MEDIUM", "LOW"];

export default function KycPage() {
  const t = useTranslations("kyc");
  const [selected, setSelected] = useState<KycProfile | null>(null);
  return (
    <div className="space-y-5">
      <PageHeader title={t("title")} subtitle={t("subtitle")} />
      <ProfileForm onSaved={setSelected} />
      {selected && <Detail profile={selected} onChange={setSelected} onClose={() => setSelected(null)} />}
      <Profiles onSelect={setSelected} />
      <Webhook />
    </div>
  );
}

function Profiles({ onSelect }: { onSelect: (p: KycProfile) => void }) {
  const t = useTranslations("kyc");
  const label = useEnumLabel("kyc");
  const [status, setStatus] = useState<KycStatus | "">("");
  const [risk, setRisk] = useState<RiskLevel | "">("");
  const [q, setQ] = useState("");
  const [page, setPage] = useState(0);
  const list = useQuery({
    queryKey: ["kyc", "profiles", status, risk, q, page],
    queryFn: () => kycApi.profiles({ status: status || undefined, risk: risk || undefined, q: q || undefined, page, size: 25 }),
    placeholderData: keepPreviousData,
  });
  return (
    <Card className="overflow-hidden">
      <CardHeader title={t("title")} actions={
        <div className="flex flex-wrap items-center gap-2 text-sm">
          <Select aria-label={t("col.status")} value={status} onChange={(e) => { setStatus(e.target.value as KycStatus | ""); setPage(0); }}>
            <option value="">{t("all")}</option>{STATUSES.map((s) => <option key={s} value={s}>{label(s)}</option>)}
          </Select>
          <Select aria-label={t("col.risk")} value={risk} onChange={(e) => { setRisk(e.target.value as RiskLevel | ""); setPage(0); }}>
            <option value="">{t("all")}</option>{RISKS.map((s) => <option key={s} value={s}>{label(s)}</option>)}
          </Select>
          <Input aria-label={t("search")} placeholder={t("search")} className="w-56" value={q} onChange={(e) => { setQ(e.target.value); setPage(0); }} />
        </div>
      } />
      <ErrorNote message={list.isError ? errorMessage(list.error) : null} />
      <DataTable<KycProfile>
        caption={t("title")}
        loading={list.isPending}
        rows={list.data?.items}
        rowKey={(p) => p.id}
        emptyTitle={t("empty")}
        emptyHint={t("emptyHint")}
        columns={[
          { key: "c", header: t("col.customer"), cell: (p) => <button type="button" className="font-medium text-jade-400 hover:underline" dir="ltr" onClick={() => onSelect(p)}>{p.customerRef}</button> },
          { key: "n", header: t("col.name"), cell: (p) => p.fullName },
          { key: "s", header: t("col.status"), cell: (p) => <EnumBadge ns="kyc" value={p.status} /> },
          { key: "r", header: t("col.risk"), cell: (p) => <Badge tone={p.riskLevel === "HIGH" ? "red" : p.riskLevel === "MEDIUM" ? "amber" : "green"} dot>{label(p.riskLevel)}</Badge> },
          { key: "f", header: t("col.flags"), cell: (p) => <>{p.pepMatch && <Badge tone="amber">{t("flags.pep")}</Badge>} {p.sanctionsMatch && <Badge tone="red">{t("flags.sanctions")}</Badge>}</> },
          { key: "v", header: t("col.review"), cell: (p) => (p.nextReviewAt ? formatDateTime(p.nextReviewAt) : "—") },
          { key: "u", header: t("col.updated"), cell: (p) => formatDateTime(p.updatedAt) },
        ]}
      />
      {list.data && <CasePagination page={list.data.page} totalPages={list.data.totalPages} totalItems={list.data.totalItems} size={list.data.size} fetching={list.isFetching} onPage={setPage} />}
    </Card>
  );
}

function ProfileForm({ onSaved }: { onSaved: (p: KycProfile) => void }) {
  const t = useTranslations("kyc");
  const label = useEnumLabel("kyc");
  const canManage = usePermission("KYC_MANAGE");
  const qc = useQueryClient();
  const [f, setF] = useState<ProfileInput>({ customerRef: "", partyType: "INDIVIDUAL", fullName: "", country: "SA" });
  const save = useMutation({
    mutationFn: () => kycApi.upsert({ ...f, country: f.country || undefined, dateOfBirth: f.dateOfBirth || undefined, registrationNo: f.registrationNo || undefined }),
    onSuccess: (p) => { notify.success(t("form.saved")); onSaved(p); qc.invalidateQueries({ queryKey: ["kyc"] }); },
    onError: (e) => notify.error(e),
  });
  if (!canManage) return null;
  const field = (k: keyof ProfileInput, w: string, type = "text") => (
    <label className="space-y-1"><span className="block text-xs text-muted">{t(`form.${k}`)}</span>
      <Input type={type} className={w} value={(f[k] as string) ?? ""} onChange={(e) => setF({ ...f, [k]: k === "country" ? e.target.value.toUpperCase() : e.target.value })} /></label>
  );
  return (
    <Card>
      <CardHeader title={t("form.title")} />
      <div className="flex flex-wrap items-end gap-3 px-5 pb-5 text-sm">
        {field("customerRef", "w-40")}
        <label className="space-y-1"><span className="block text-xs text-muted">{t("form.partyType")}</span>
          <Select value={f.partyType} onChange={(e) => setF({ ...f, partyType: e.target.value as PartyType })}>
            {(["INDIVIDUAL", "BUSINESS"] as const).map((p) => <option key={p} value={p}>{label(p)}</option>)}
          </Select></label>
        {field("fullName", "w-64")}
        {field("country", "w-20")}
        {f.partyType === "INDIVIDUAL" ? field("dateOfBirth", "w-40", "date") : field("registrationNo", "w-40")}
        <Button disabled={!f.customerRef.trim() || !f.fullName.trim() || save.isPending} onClick={() => save.mutate()}>{t("form.save")}</Button>
      </div>
    </Card>
  );
}

function Detail({ profile, onChange, onClose }: { profile: KycProfile; onChange: (p: KycProfile) => void; onClose: () => void }) {
  const t = useTranslations("kyc");
  const label = useEnumLabel("kyc");
  const canReview = usePermission("KYC_REVIEW");
  const canManage = usePermission("KYC_MANAGE");
  const qc = useQueryClient();
  const [note, setNote] = useState("");
  const events = useQuery({ queryKey: ["kyc", "events", profile.id, profile.updatedAt], queryFn: () => kycApi.events(profile.id) });
  const done = (p: KycProfile) => { onChange(p); setNote(""); qc.invalidateQueries({ queryKey: ["kyc"] }); };
  const decide = useMutation({
    mutationFn: (d: "VERIFY" | "REJECT") => kycApi.decide(profile.id, d, note),
    onSuccess: (p) => { notify.success(t("detail.decided")); done(p); },
    onError: (e) => notify.error(e),
  });
  const rescreen = useMutation({ mutationFn: () => kycApi.rescreen(profile.id), onSuccess: done, onError: (e) => notify.error(e) });
  const open = profile.status === "PENDING" || profile.status === "EXPIRED";
  return (
    <Card>
      <CardHeader title={t("detail.title", { ref: profile.customerRef })} subtitle={profile.fullName}
        actions={<Button size="sm" variant="ghost" onClick={onClose}>{t("detail.close")}</Button>} />
      <div className="grid gap-5 px-5 pb-5 text-sm lg:grid-cols-2">
        <div className="space-y-3">
          <p className="flex flex-wrap gap-2"><EnumBadge ns="kyc" value={profile.status} /> <EnumBadge ns="kyc" value={profile.riskLevel} /> <EnumBadge ns="kyc" value={profile.partyType} /></p>
          <div><p className="text-xs text-muted">{t("detail.reasons")}</p><p>{profile.riskReasons.length ? profile.riskReasons.map(label).join(", ") : "—"}</p></div>
          <div><p className="text-xs text-muted">{t("detail.screening")}</p><p>{profile.screeningDetail ?? t("detail.noMatches")}</p>
            {profile.lastScreenedAt && <p className="text-xs text-muted">{formatDateTime(profile.lastScreenedAt)}</p>}</div>
          {profile.provider && <div><p className="text-xs text-muted">{t("detail.provider")}</p><p dir="ltr">{profile.provider} {profile.providerRef} {profile.providerStatus}</p></div>}
          {profile.decisionNote && <div><p className="text-xs text-muted">{t("detail.decision")}</p><p>{profile.decisionNote} — {profile.decidedByEmail}</p></div>}
          {canReview && profile.status !== "REJECTED" && (
            <div className="space-y-2">
              <Textarea aria-label={t("detail.decision")} placeholder={t("detail.notePlaceholder")} maxLength={1000} value={note} onChange={(e) => setNote(e.target.value)} />
              <div className="flex gap-2">
                {open && <Button size="sm" disabled={decide.isPending} onClick={() => decide.mutate("VERIFY")}>{t("detail.verify")}</Button>}
                <Button size="sm" variant="danger" disabled={decide.isPending || !note.trim()} onClick={() => decide.mutate("REJECT")}>{t("detail.reject")}</Button>
                {canManage && <Button size="sm" variant="secondary" disabled={rescreen.isPending} onClick={() => rescreen.mutate()}>{t("detail.rescreen")}</Button>}
              </div>
            </div>
          )}
        </div>
        <div>
          <p className="mb-2 text-xs text-muted">{t("detail.history")}</p>
          <ol className="space-y-2">
            {events.data?.map((e) => (
              <li key={e.id} className="rounded-lg border border-border p-2">
                <p className="font-medium">{e.type} {e.toStatus && <span className="text-muted">→ {label(e.toStatus)}</span>}</p>
                <p className="text-xs text-muted">{formatDateTime(e.occurredAt)} · {e.actor}</p>
                {e.note && <p className="text-xs">{e.note}</p>}
              </li>
            ))}
          </ol>
        </div>
      </div>
    </Card>
  );
}

function Webhook() {
  const t = useTranslations("kyc");
  const canManage = usePermission("KYC_MANAGE");
  const qc = useQueryClient();
  const hook = useQuery({ queryKey: ["kyc", "webhook"], queryFn: kycApi.webhook, enabled: canManage });
  const [secret, setSecret] = useState<string | null>(null);
  const rotate = useMutation({
    mutationFn: kycApi.rotate,
    onSuccess: (w) => { notify.success(t("webhook.rotated")); setSecret(w.secret ?? null); qc.invalidateQueries({ queryKey: ["kyc", "webhook"] }); },
    onError: (e) => notify.error(e),
  });
  if (!canManage) return null;
  const origin = typeof window === "undefined" ? "" : window.location.origin;
  return (
    <Card>
      <CardHeader title={t("webhook.title")} subtitle={t("webhook.help")} actions={<Button size="sm" variant="secondary" disabled={rotate.isPending} onClick={() => rotate.mutate()}>{t("webhook.rotate")}</Button>} />
      <div className="space-y-2 px-5 pb-5 text-sm">
        <ErrorNote message={hook.isError ? errorMessage(hook.error) : null} />
        {hook.data?.configured ? <p><span className="text-muted">{t("webhook.url")}: </span><code dir="ltr" className="break-all">{origin}{hook.data.path}</code></p> : <p>{t("webhook.none")}</p>}
        {hook.data?.configured && <p><span className="text-muted">{t("webhook.sumsubUrl")}: </span><code dir="ltr" className="break-all">{origin}{hook.data.path}/sumsub</code><br /><span className="text-xs text-muted">{t("webhook.sumsubHelp")}</span></p>}
        {secret && <p><span className="text-muted">{t("webhook.secret")}: </span><code dir="ltr" className="break-all">{secret}</code></p>}
      </div>
    </Card>
  );
}
