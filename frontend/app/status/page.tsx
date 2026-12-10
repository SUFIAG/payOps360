"use client";

import { useQuery } from "@tanstack/react-query";
import { useLocale, useTranslations } from "next-intl";
import { fetchPublicStatus, type StatusIncident } from "@/lib/api/phase5";
import { formatDateTime } from "@/lib/utils";
import { Card, CardBody, CardHeader, ErrorNote, Skeleton } from "@/components/ui/primitives";
import { EnumBadge, useEnumLabel } from "@/components/phase5/ui";

/** Public status page: no sign-in, refreshes every minute. Arabic text falls back to English. */
export default function StatusPage() {
  const t = useTranslations("ops.public");
  const label = useEnumLabel("ops");
  const ar = useLocale() === "ar";
  const status = useQuery({ queryKey: ["public-status"], queryFn: fetchPublicStatus, refetchInterval: 60_000 });
  const s = status.data;
  const text = (en?: string, arText?: string) => (ar && arText ? arText : en ?? "");
  const Incident = ({ i }: { i: StatusIncident }) => (
    <li className="space-y-1 border-b border-border/60 py-3 last:border-0">
      <p className="font-medium">{text(i.titleEn, i.titleAr)} <EnumBadge ns="ops" value={i.state} /></p>
      <p className="text-xs text-muted">{i.components.map(label).join(", ")}{i.scheduledStart ? ` · ${formatDateTime(i.scheduledStart)} – ${formatDateTime(i.scheduledEnd)}` : ""}</p>
      {i.updates.slice(0, 3).map((u, k) => <p key={k} className="text-sm"><span className="text-muted">{formatDateTime(u.createdAt)} · {label(u.state)}:</span> {text(u.bodyEn, u.bodyAr)}</p>)}
    </li>
  );
  return (
    <main className="mx-auto max-w-3xl space-y-5 px-4 py-10">
      <header className="space-y-1">
        <h1 className="text-2xl font-semibold">{t("title")}</h1>
        <p className="text-sm text-muted">{t("subtitle")}</p>
      </header>
      <ErrorNote message={status.isError ? t("unavailable") : null} />
      {!s ? <Skeleton className="h-48 w-full" /> : (
        <>
          <Card><CardBody className="flex items-center justify-between">
            <p className="text-lg font-medium">{s.overall === "OPERATIONAL" ? t("allOk") : t("issues")}</p>
            <EnumBadge ns="ops" value={s.overall} />
          </CardBody></Card>
          <Card>
            <CardHeader title={t("components")} />
            <CardBody>
              <ul className="divide-y divide-border/60">
                {s.components.map((c) => (
                  <li key={c.id} className="flex items-center justify-between py-2 text-sm">
                    <span>{label(c.id)}{(c.noteEn || c.noteAr) && <span className="block text-xs text-muted">{text(c.noteEn, c.noteAr)}</span>}</span>
                    <EnumBadge ns="ops" value={c.maintenance ? "IN_PROGRESS" : c.status} />
                  </li>
                ))}
              </ul>
            </CardBody>
          </Card>
          {s.activeIncidents.length > 0 && <Card><CardHeader title={t("active")} /><CardBody><ul>{s.activeIncidents.map((i) => <Incident key={i.id} i={i} />)}</ul></CardBody></Card>}
          {s.maintenance.length > 0 && <Card><CardHeader title={t("maintenance")} /><CardBody><ul>{s.maintenance.map((i) => <Incident key={i.id} i={i} />)}</ul></CardBody></Card>}
          <Card><CardHeader title={t("recent")} /><CardBody>{s.recent.length ? <ul>{s.recent.map((i) => <Incident key={i.id} i={i} />)}</ul> : <p className="text-sm text-muted">{t("noRecent")}</p>}</CardBody></Card>
          <p className="text-center text-xs text-muted">{t("updated", { time: formatDateTime(s.generatedAt) })} · <a className="hover:underline" href="/api/v1/public/status/feed">Atom</a></p>
        </>
      )}
    </main>
  );
}
