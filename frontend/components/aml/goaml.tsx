"use client";

import { useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useTranslations } from "next-intl";
import { CheckCircle2, Send, TriangleAlert } from "lucide-react";
import { errorMessage } from "@/lib/api/client";
import { goAmlApi, type GoAmlSettings, type GoAmlSettingsInput } from "@/lib/api/phase5";
import { notify } from "@/lib/toast";
import { confirmAction } from "@/components/ui/confirm";
import { formatDateTime } from "@/lib/utils";
import { Badge, Button, Card, CardBody, CardHeader, ErrorNote, Input, Label, Select, Skeleton } from "@/components/ui/primitives";

/** "KEY=VALUE" per line <-> map. */
function toLines(map: Record<string, string>) {
  return Object.entries(map).map(([k, v]) => `${k}=${v}`).join("\n");
}
function fromLines(text: string) {
  const map: Record<string, string> = {};
  for (const line of text.split("\n")) {
    const i = line.indexOf("=");
    if (i > 0) map[line.slice(0, i).trim()] = line.slice(i + 1).trim();
  }
  return map;
}

export function GoAmlSettingsCard() {
  const t = useTranslations("aml.goaml");
  const view = useQuery({ queryKey: ["aml", "goaml"], queryFn: goAmlApi.settings });
  if (view.isError) return <ErrorNote message={errorMessage(view.error)} />;
  if (!view.data) return <Skeleton className="h-96 w-full" />;
  return <GoAmlForm key={view.data.settings.updatedAt ?? "new"} settings={view.data.settings} gaps={view.data.gaps} gateway={view.data.gatewayConfigured} t={t} />;
}

function GoAmlForm({ settings, gaps, gateway, t }: { settings: GoAmlSettings; gaps: string[]; gateway: boolean; t: ReturnType<typeof useTranslations> }) {
  const qc = useQueryClient();
  const [s, setS] = useState<GoAmlSettingsInput>({ ...settings });
  const [transmode, setTransmode] = useState(toLines(settings.transmodeCodes));
  const [indicators, setIndicators] = useState(toLines(settings.indicatorCodes));
  const [credential, setCredential] = useState("");
  const save = useMutation({
    mutationFn: () => goAmlApi.update({ ...s, transmodeCodes: fromLines(transmode), indicatorCodes: fromLines(indicators), credential: credential || undefined }),
    onSuccess: (v) => { notify.success(t("saved")); setCredential(""); qc.setQueryData(["aml", "goaml"], v); },
    onError: (e) => notify.error(e),
  });
  const field = (key: keyof GoAmlSettingsInput, id: string, opts: { dir?: "ltr"; max?: number } = {}) => (
    <div>
      <Label htmlFor={id}>{t(`fields.${key}`)}</Label>
      <Input id={id} dir={opts.dir} maxLength={opts.max ?? 255} value={(s[key] as string | undefined) ?? ""} onChange={(e) => setS({ ...s, [key]: e.target.value })} />
    </div>
  );
  return (
    <Card>
      <CardHeader title={t("title")} subtitle={t("subtitle")}
        actions={gaps.length === 0 ? <Badge tone="green" dot>{t("complete")}</Badge> : <Badge tone="amber" dot>{t("incomplete", { count: gaps.length })}</Badge>} />
      <CardBody>
        <form className="space-y-4" onSubmit={(e) => { e.preventDefault(); save.mutate(); }}>
          {gaps.length > 0 && <p role="note" className="text-xs text-warning">{t("gapsHint")} {gaps.map((g) => t(`gaps.${g}`)).join(" · ")}</p>}
          <div className="grid gap-3 sm:grid-cols-2">
            {field("rentityId", "g-rid", { dir: "ltr", max: 50 })}
            {field("rentityBranch", "g-branch")}
            {field("reportingFirstName", "g-fn", { max: 100 })}
            {field("reportingLastName", "g-ln", { max: 100 })}
            {field("reportingEmail", "g-em", { dir: "ltr" })}
            {field("reportingOccupation", "g-occ")}
            {field("currencyCodeLocal", "g-cur", { dir: "ltr", max: 3 })}
            {field("fundsCode", "g-funds", { dir: "ltr", max: 50 })}
          </div>
          <div className="grid gap-3 sm:grid-cols-2">
            <div>
              <Label htmlFor="g-tm">{t("fields.transmodeCodes")}</Label>
              <textarea id="g-tm" dir="ltr" rows={4} className="w-full rounded-lg border border-border bg-surface px-3 py-2 font-mono text-xs" value={transmode} onChange={(e) => setTransmode(e.target.value)} placeholder={"DEFAULT=…\nCARD=…\nBANK_TRANSFER=…"} />
            </div>
            <div>
              <Label htmlFor="g-ind">{t("fields.indicatorCodes")}</Label>
              <textarea id="g-ind" dir="ltr" rows={4} className="w-full rounded-lg border border-border bg-surface px-3 py-2 font-mono text-xs" value={indicators} onChange={(e) => setIndicators(e.target.value)} placeholder={"DEFAULT=…\nSTRUCTURING=…"} />
            </div>
          </div>
          <p className="text-xs text-muted">{t("codesHint")}</p>
          <div className="grid gap-3 sm:grid-cols-2">
            <div>
              <Label htmlFor="g-mode">{t("fields.submissionMode")}</Label>
              <Select id="g-mode" value={s.submissionMode} onChange={(e) => setS({ ...s, submissionMode: e.target.value as "MANUAL" | "HTTPS" })}>
                <option value="MANUAL">{t("mode.MANUAL")}</option>
                <option value="HTTPS" disabled={!gateway}>{t("mode.HTTPS")}{gateway ? "" : ` (${t("mode.unavailable")})`}</option>
              </Select>
            </div>
            {s.submissionMode === "HTTPS" && (
              <div>
                <Label htmlFor="g-cred">{t("fields.credential")}</Label>
                <Input id="g-cred" type="password" dir="ltr" autoComplete="off" value={credential} onChange={(e) => setCredential(e.target.value)} placeholder={settings.credentialStored ? t("credentialStored") : ""} />
              </div>
            )}
          </div>
          <div className="flex justify-end"><Button type="submit" loading={save.isPending}>{t("save")}</Button></div>
        </form>
      </CardBody>
    </Card>
  );
}

/** Readiness checklist and electronic submission on the case page. */
export function StrFilingCard({ caseId, escalated }: { caseId: number; escalated: boolean }) {
  const t = useTranslations("aml.goaml");
  const qc = useQueryClient();
  const readiness = useQuery({ queryKey: ["aml", "str-ready", caseId], queryFn: () => goAmlApi.readiness(caseId) });
  const settings = useQuery({ queryKey: ["aml", "goaml"], queryFn: goAmlApi.settings });
  const submissions = useQuery({ queryKey: ["aml", "str-subs", caseId], queryFn: () => goAmlApi.submissions(caseId) });
  const submit = useMutation({
    mutationFn: () => goAmlApi.submit(caseId),
    onSuccess: (r) => {
      if (r.success) notify.success(t("submitted", { ref: r.fiuReference ?? "—" }));
      else notify.error(new Error(t("submitFailed", { detail: r.detail ?? String(r.httpStatus ?? "") })));
      void qc.invalidateQueries({ queryKey: ["aml"] });
    },
    onError: (e) => notify.error(e),
  });
  const electronic = settings.data?.settings.submissionMode === "HTTPS" && settings.data.gatewayConfigured;
  const ask = async () => {
    if (await confirmAction({ title: t("submitConfirm.title"), description: t("submitConfirm.body"), confirmLabel: t("submitConfirm.action"), tone: "danger" })) submit.mutate();
  };
  const r = readiness.data;
  return (
    <Card>
      <CardHeader title={t("filingTitle")} subtitle={electronic ? t("filingElectronic") : t("filingManual")}
        actions={r && (r.ready ? <Badge tone="green" dot>{t("ready")}</Badge> : <Badge tone="amber" dot>{t("notReady")}</Badge>)} />
      <CardBody className="space-y-3 text-sm">
        {readiness.isError && <ErrorNote message={errorMessage(readiness.error)} />}
        {r && !r.ready && (
          <ul className="space-y-1">
            {r.gaps.map((g) => <li key={g} className="flex items-center gap-2 text-xs text-warning"><TriangleAlert className="h-3.5 w-3.5" aria-hidden /> {t(`gaps.${g}`)}</li>)}
          </ul>
        )}
        {r?.ready && <p className="flex items-center gap-2 text-xs text-jade-400"><CheckCircle2 className="h-3.5 w-3.5" aria-hidden /> {t("readyHint")}</p>}
        {electronic && (
          <Button size="sm" onClick={ask} disabled={!r?.ready || !escalated} loading={submit.isPending}><Send className="h-4 w-4" aria-hidden /> {t("submit")}</Button>
        )}
        {(submissions.data?.length ?? 0) > 0 && (
          <ul className="space-y-1 text-xs">
            {submissions.data!.map((s, i) => (
              <li key={i} className="ltr-nums">
                <Badge tone={s.success ? "green" : "red"}>{s.success ? t("ok") : t("failed")}</Badge> {formatDateTime(s.submittedAt)} · {s.submittedByEmail}
                {s.fiuReference && <> · <span dir="ltr" className="font-mono">{s.fiuReference}</span></>}
              </li>
            ))}
          </ul>
        )}
      </CardBody>
    </Card>
  );
}
