"use client";

import { useState } from "react";
import Link from "next/link";
import { keepPreviousData, useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useTranslations } from "next-intl";
import { ChevronLeft, ChevronRight, Lock, RefreshCw, Search, ShieldCheck } from "lucide-react";
import { errorMessage } from "@/lib/api/client";
import { errorCode, screeningApi } from "@/lib/api/connectors-screening";
import { usePermission } from "@/lib/auth/session";
import { notify } from "@/lib/toast";
import { countryName, flag, formatDateTime, formatNumber, formatPercent } from "@/lib/utils";
import { confirmAction } from "@/components/ui/confirm";
import { Dialog, DialogClose, DialogContent } from "@/components/ui/dialog";
import {
  Badge, Button, Card, CardBody, CardHeader, Empty, ErrorNote, Input, Label, PageHeader, Segmented, Select, Skeleton, Textarea,
  type Tone,
} from "@/components/ui/primitives";
import type {
  SanctionsListVersionStatus, SanctionsRefreshOutcome, ScreeningCheckResult, ScreeningHit, ScreeningHitStatus,
} from "@/types/api";

type Tab = "hits" | "lists" | "check";
type HitFilter = ScreeningHitStatus | "ALL";
type Decision = Exclude<ScreeningHitStatus, "OPEN">;

const PAGE_SIZE = 25;
const HIT_FILTERS: HitFilter[] = ["OPEN", "FALSE_POSITIVE", "CONFIRMED", "ALL"];
const HIT_TONES: Record<ScreeningHitStatus, Tone> = { OPEN: "amber", FALSE_POSITIVE: "gray", CONFIRMED: "red" };
const VERSION_TONES: Record<SanctionsListVersionStatus, Tone> = { APPLIED: "green", UNCHANGED: "blue", REJECTED: "amber", FAILED: "red" };

/** Score in [0, 1] as a percentage. */
const pct = (score: number) => formatPercent(score * 100, 1);

/** Translated message for a known screening error code, else the generic error text. */
function useScreeningError() {
  const t = useTranslations("screening.errors");
  return (e: unknown) => {
    const code = errorCode(e);
    return code && t.has(code) ? t(code) : errorMessage(e);
  };
}

export default function ScreeningPage() {
  const t = useTranslations("screening");
  const canReview = usePermission("SCREENING_REVIEW");
  const [tab, setTab] = useState<Tab>("hits");

  if (!canReview) {
    return (
      <div>
        <PageHeader title={t("title")} />
        <Card><Empty icon={<Lock className="h-8 w-8" aria-hidden />} title={t("restricted.title")} hint={t("restricted.hint")} /></Card>
      </div>
    );
  }

  return (
    <div className="space-y-6">
      <PageHeader
        title={t("title")}
        subtitle={t("subtitle")}
        actions={<Segmented value={tab} onChange={setTab} options={(["hits", "lists", "check"] as Tab[]).map((v) => ({ value: v, label: t(`tabs.${v}`) }))} />}
      />
      <p className="flex items-start gap-2 rounded-lg border border-border bg-surface-2 px-3 py-2 text-xs text-muted">
        <ShieldCheck className="mt-0.5 h-4 w-4 shrink-0 text-jade-400" aria-hidden />
        {t("coverage")}
      </p>
      {tab === "hits" && <HitsTab />}
      {tab === "lists" && <ListsTab />}
      {tab === "check" && <CheckTab />}
    </div>
  );
}

// ------------------------------------------------------------------ hits
function HitsTab() {
  const t = useTranslations("screening");
  const [filter, setFilter] = useState<HitFilter>("OPEN");
  const [page, setPage] = useState(0);
  const [reviewing, setReviewing] = useState<ScreeningHit | null>(null);
  const status = filter === "ALL" ? undefined : filter;
  const hits = useQuery({
    queryKey: ["screening", "hits", status, page],
    queryFn: () => screeningApi.hits(status, page, PAGE_SIZE),
    placeholderData: keepPreviousData,
  });

  return (
    <div className="space-y-3">
      <div className="flex flex-wrap items-center gap-2">
        <Label htmlFor="hit-status" className="mb-0">{t("hits.filter")}</Label>
        <Select id="hit-status" className="w-auto" value={filter} onChange={(e) => { setFilter(e.target.value as HitFilter); setPage(0); }}>
          {HIT_FILTERS.map((f) => <option key={f} value={f}>{t(`hitStatus.${f}`)}</option>)}
        </Select>
      </div>
      <ErrorNote message={hits.isError ? errorMessage(hits.error) : null} />
      <Card className="overflow-x-auto">
        {hits.isPending ? (
          <div className="space-y-2 p-4">{Array.from({ length: 5 }, (_, i) => <Skeleton key={i} className="h-10 w-full" />)}</div>
        ) : hits.data && hits.data.items.length === 0 ? (
          <Empty icon={<ShieldCheck className="h-8 w-8" aria-hidden />} title={t("hits.empty")} />
        ) : (
          <table className="w-full text-sm">
            <caption className="sr-only">{t("tabs.hits")}</caption>
            <thead className="text-xs text-muted">
              <tr className="border-b border-border">
                <th scope="col" className="px-4 py-2 text-start font-medium">{t("hits.payment")}</th>
                <th scope="col" className="px-4 py-2 text-start font-medium">{t("hits.screenedName")}</th>
                <th scope="col" className="px-4 py-2 text-start font-medium">{t("hits.country")}</th>
                <th scope="col" className="px-4 py-2 text-start font-medium">{t("hits.source")}</th>
                <th scope="col" className="px-4 py-2 text-start font-medium">{t("hits.matchedName")}</th>
                <th scope="col" className="px-4 py-2 text-end font-medium">{t("hits.score")}</th>
                <th scope="col" className="px-4 py-2 text-start font-medium">{t("hits.status")}</th>
                <th scope="col" className="px-4 py-2"><span className="sr-only">{t("hits.actions")}</span></th>
              </tr>
            </thead>
            <tbody>
              {hits.data?.items.map((h) => (
                <tr key={h.id} className="border-b border-border/60 align-top">
                  <td className="px-4 py-2.5">
                    <Link href={`/payments/${encodeURIComponent(h.paymentReference)}`} className="font-mono text-xs text-jade-400 hover:underline" dir="ltr">
                      {h.paymentReference}
                    </Link>
                    <div className="text-[11px] text-muted">{formatDateTime(h.createdAt)}</div>
                  </td>
                  <td className="px-4 py-2.5">{h.screenedName}</td>
                  <td className="px-4 py-2.5">{h.screenedCountry ? `${flag(h.screenedCountry)} ${countryName(h.screenedCountry)}` : "—"}</td>
                  <td className="px-4 py-2.5"><Badge tone="ink">{t(`sources.${h.listSource}`)}</Badge></td>
                  <td className="px-4 py-2.5">
                    {h.matchedName ?? "—"}
                    {h.listRef && <div className="font-mono text-[11px] text-muted" dir="ltr">{h.listRef}</div>}
                  </td>
                  <td className="px-4 py-2.5 text-end ltr-nums">{pct(h.score)}</td>
                  <td className="px-4 py-2.5">
                    <Badge tone={HIT_TONES[h.status]} dot>{t(`hitStatus.${h.status}`)}</Badge>
                    {h.reviewedBy && <div className="mt-1 text-[11px] text-muted">{t("hits.reviewedBy", { user: h.reviewedBy })}</div>}
                  </td>
                  <td className="px-4 py-2.5 text-end">
                    {h.status === "OPEN" && (
                      <Button size="sm" variant="secondary" onClick={() => setReviewing(h)}>{t("hits.review")}</Button>
                    )}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
        {hits.data && hits.data.totalItems > 0 && (
          <div className="flex flex-wrap items-center justify-between gap-3 border-t border-border px-4 py-3 text-xs text-muted">
            <span>{t("hits.total", { count: formatNumber(hits.data.totalItems) })}</span>
            <div className="flex items-center gap-2">
              <Button variant="secondary" size="sm" onClick={() => setPage(page - 1)} disabled={page <= 0} aria-label={t("hits.previousPage")}>
                <ChevronLeft className="h-4 w-4 rtl:rotate-180" aria-hidden />
              </Button>
              <span>{t("hits.page", { page: formatNumber(page + 1), pages: formatNumber(Math.max(hits.data.totalPages, 1)) })}</span>
              <Button variant="secondary" size="sm" onClick={() => setPage(page + 1)} disabled={page + 1 >= hits.data.totalPages} aria-label={t("hits.nextPage")}>
                <ChevronRight className="h-4 w-4 rtl:rotate-180" aria-hidden />
              </Button>
            </div>
          </div>
        )}
      </Card>
      {reviewing && <ReviewDialog hit={reviewing} onClose={() => setReviewing(null)} />}
    </div>
  );
}

function ReviewDialog({ hit, onClose }: { hit: ScreeningHit; onClose: () => void }) {
  const t = useTranslations("screening");
  const tc = useTranslations("common.actions");
  const queryClient = useQueryClient();
  const errorText = useScreeningError();
  const [decision, setDecision] = useState<Decision>("FALSE_POSITIVE");
  const [note, setNote] = useState("");
  const [error, setError] = useState<string | null>(null);

  const review = useMutation({
    mutationFn: () => screeningApi.review(hit.id, decision, note.trim()),
    onSuccess: (result) => {
      queryClient.invalidateQueries({ queryKey: ["screening", "hits"] });
      notify.success(t("review.done", { decision: t(`hitStatus.${result.hit.status}`) }), result.paymentNote ?? undefined);
      onClose();
    },
    onError: (e) => {
      if (errorCode(e) === "HIT_ALREADY_REVIEWED") {
        queryClient.invalidateQueries({ queryKey: ["screening", "hits"] });
        notify.info(t("errors.HIT_ALREADY_REVIEWED"));
        onClose();
        return;
      }
      setError(errorText(e));
    },
  });

  const submit = (e: React.FormEvent) => {
    e.preventDefault();
    setError(null);
    review.mutate();
  };

  return (
    <Dialog open onOpenChange={(o) => !o && onClose()}>
      <DialogContent title={t("review.title")} description={t("review.description", { name: hit.screenedName, matched: hit.matchedName ?? "—", score: pct(hit.score) })}>
        <form onSubmit={submit} className="space-y-4">
          <fieldset>
            <legend className="mb-2 text-sm font-medium">{t("review.decision")}</legend>
            <div className="space-y-2">
              {(["FALSE_POSITIVE", "CONFIRMED"] as Decision[]).map((d) => (
                <label key={d} className="flex items-start gap-2 text-sm">
                  <input type="radio" name="decision" value={d} checked={decision === d} onChange={() => setDecision(d)} className="mt-1 accent-jade-600" />
                  <span>
                    <span className="font-medium">{t(`hitStatus.${d}`)}</span>
                    <span className="block text-xs text-muted">{t(`review.hint.${d}`)}</span>
                  </span>
                </label>
              ))}
            </div>
          </fieldset>
          <div>
            <Label htmlFor="review-note">{t("review.note")}</Label>
            <Textarea id="review-note" value={note} onChange={(e) => setNote(e.target.value)} maxLength={1000} required aria-required rows={4}
              placeholder={t("review.notePlaceholder")} />
          </div>
          <ErrorNote message={error} />
          <div className="flex justify-end gap-2">
            <DialogClose asChild><Button type="button" variant="ghost">{tc("cancel")}</Button></DialogClose>
            <Button type="submit" variant={decision === "CONFIRMED" ? "danger" : "primary"} loading={review.isPending}
              disabled={!note.trim() || review.isPending}>
              {t("review.submit")}
            </Button>
          </div>
        </form>
      </DialogContent>
    </Dialog>
  );
}

// ------------------------------------------------------------------ lists
function ListsTab() {
  const t = useTranslations("screening");
  const canRefresh = usePermission("USER_MANAGE");
  const queryClient = useQueryClient();
  const errorText = useScreeningError();
  const overview = useQuery({ queryKey: ["screening", "lists"], queryFn: screeningApi.lists });
  const [outcomes, setOutcomes] = useState<SanctionsRefreshOutcome[] | null>(null);

  const refresh = useMutation({
    mutationFn: screeningApi.refreshLists,
    onSuccess: (data) => {
      setOutcomes(data);
      queryClient.invalidateQueries({ queryKey: ["screening", "lists"] });
      notify.success(t("lists.refreshed"));
    },
    onError: (e) => notify.error(new Error(errorText(e))),
  });

  const askRefresh = async () => {
    const ok = await confirmAction({ title: t("lists.confirm.title"), description: t("lists.confirm.body"), confirmLabel: t("lists.confirm.action") });
    if (ok) refresh.mutate();
  };

  const o = overview.data;
  return (
    <div className="space-y-4">
      <ErrorNote message={overview.isError ? errorMessage(overview.error) : null} />
      <Card>
        <CardHeader
          title={t("lists.title")}
          subtitle={o ? t("lists.index", { entries: formatNumber(o.indexedEntries), names: formatNumber(o.indexedNames), at: formatDateTime(o.indexLoadedAt ?? undefined) }) : undefined}
          actions={canRefresh && (
            <Button size="sm" variant="secondary" onClick={askRefresh} loading={refresh.isPending}>
              <RefreshCw className="h-3.5 w-3.5" aria-hidden />{t("lists.refresh")}
            </Button>
          )}
        />
        <CardBody className="overflow-x-auto">
          {!o ? <Skeleton className="h-24" /> : (
            <table className="w-full text-sm">
              <caption className="sr-only">{t("lists.title")}</caption>
              <thead className="text-xs text-muted">
                <tr className="border-b border-border">
                  <th scope="col" className="py-2 text-start font-medium">{t("lists.source")}</th>
                  <th scope="col" className="py-2 text-end font-medium">{t("lists.entries")}</th>
                  <th scope="col" className="py-2 ps-4 text-start font-medium">{t("lists.lastApplied")}</th>
                  <th scope="col" className="py-2 ps-4 text-start font-medium">{t("lists.latestAttempt")}</th>
                </tr>
              </thead>
              <tbody>
                {o.lists.map((l) => (
                  <tr key={l.source} className="border-b border-border/60 align-top">
                    <th scope="row" className="py-2.5 text-start font-medium">{t(`sources.${l.source}`)}</th>
                    <td className="py-2.5 text-end ltr-nums">{formatNumber(l.entryCount)}</td>
                    <td className="py-2.5 ps-4">{l.lastApplied ? formatDateTime(l.lastApplied.fetchedAt) : t("lists.never")}</td>
                    <td className="py-2.5 ps-4">
                      {l.latestAttempt ? (
                        <div>
                          <Badge tone={VERSION_TONES[l.latestAttempt.status]}>{t(`versionStatus.${l.latestAttempt.status}`)}</Badge>
                          <span className="ms-2 text-xs text-muted">{formatDateTime(l.latestAttempt.fetchedAt)}</span>
                          {l.latestAttempt.message && <p className="mt-1 text-xs text-muted">{l.latestAttempt.message}</p>}
                        </div>
                      ) : t("lists.never")}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          )}
          {!canRefresh && <p className="mt-3 text-xs text-muted">{t("lists.refreshRestricted")}</p>}
        </CardBody>
      </Card>

      {outcomes && (
        <Card>
          <CardHeader title={t("lists.resultTitle")} />
          <CardBody>
            <ul className="space-y-2 text-sm">
              {outcomes.map((r) => (
                <li key={r.source} className="flex flex-wrap items-center gap-2">
                  <span className="font-medium">{t(`sources.${r.source}`)}</span>
                  <Badge tone={VERSION_TONES[r.status]}>{t(`versionStatus.${r.status}`)}</Badge>
                  <span className="text-xs text-muted ltr-nums">
                    {t("lists.resultCounts", { previous: formatNumber(r.previousCount), current: formatNumber(r.entryCount) })}
                  </span>
                  {r.message && <span className="text-xs text-muted">{r.message}</span>}
                </li>
              ))}
            </ul>
          </CardBody>
        </Card>
      )}
    </div>
  );
}

// ------------------------------------------------------------------ ad-hoc check
function CheckTab() {
  const t = useTranslations("screening");
  const errorText = useScreeningError();
  const [name, setName] = useState("");
  const [country, setCountry] = useState("");
  const [result, setResult] = useState<ScreeningCheckResult | null>(null);
  const countryValid = !country || /^[A-Za-z]{2}$/.test(country);

  const check = useMutation({
    mutationFn: () => screeningApi.check(name.trim(), country.trim().toUpperCase() || undefined),
    onSuccess: setResult,
  });

  const submit = (e: React.FormEvent) => {
    e.preventDefault();
    if (name.trim() && countryValid) check.mutate();
  };

  return (
    <div className="space-y-4">
      <Card>
        <CardBody className="pt-5">
          <form onSubmit={submit} className="grid gap-3 sm:grid-cols-[1fr_8rem_auto] sm:items-end">
            <div>
              <Label htmlFor="check-name">{t("check.name")}</Label>
              <Input id="check-name" value={name} onChange={(e) => setName(e.target.value)} maxLength={140} required aria-required
                placeholder={t("check.namePlaceholder")} />
            </div>
            <div>
              <Label htmlFor="check-country">{t("check.country")}</Label>
              <Input id="check-country" value={country} onChange={(e) => setCountry(e.target.value)} maxLength={2} dir="ltr"
                placeholder="SA" aria-invalid={!countryValid} aria-describedby="check-country-hint" />
            </div>
            <Button type="submit" loading={check.isPending} disabled={!name.trim() || !countryValid || check.isPending}>
              <Search className="h-4 w-4" aria-hidden />{t("check.submit")}
            </Button>
          </form>
          <p id="check-country-hint" className={countryValid ? "mt-2 text-xs text-muted" : "mt-2 text-xs text-danger"}>{t("check.countryHint")}</p>
          <ErrorNote message={check.isError ? errorText(check.error) : null} />
        </CardBody>
      </Card>

      {result && (
        <Card>
          <CardHeader
            title={t("check.resultTitle")}
            subtitle={t("check.threshold", { threshold: pct(result.threshold) })}
            actions={<Badge tone={result.status === "CLEAR" ? "green" : result.status === "NOT_SCREENED" ? "gray" : "amber"} dot>{t(`outcome.${result.status}`)}</Badge>}
          />
          <CardBody className="space-y-3 overflow-x-auto">
            {!result.listsLoaded && <ErrorNote message={t("check.listsNotLoaded")} />}
            {result.countryHighRisk && <p className="text-sm text-warning">{t("check.countryHighRisk")}</p>}
            {result.candidates.length === 0 ? (
              <p className="py-4 text-center text-sm text-muted">{t("check.noCandidates")}</p>
            ) : (
              <table className="w-full text-sm">
                <caption className="sr-only">{t("check.resultTitle")}</caption>
                <thead className="text-xs text-muted">
                  <tr className="border-b border-border">
                    <th scope="col" className="py-2 text-start font-medium">{t("check.primaryName")}</th>
                    <th scope="col" className="py-2 ps-3 text-start font-medium">{t("hits.matchedName")}</th>
                    <th scope="col" className="py-2 ps-3 text-start font-medium">{t("hits.source")}</th>
                    <th scope="col" className="py-2 ps-3 text-start font-medium">{t("check.entryType")}</th>
                    <th scope="col" className="py-2 ps-3 text-start font-medium">{t("check.countries")}</th>
                    <th scope="col" className="py-2 ps-3 text-end font-medium">{t("hits.score")}</th>
                  </tr>
                </thead>
                <tbody>
                  {result.candidates.map((c) => (
                    <tr key={`${c.listSource}-${c.listRef}-${c.matchedName}`} className="border-b border-border/60 align-top">
                      <td className="py-2.5">
                        {c.primaryName}
                        <div className="font-mono text-[11px] text-muted" dir="ltr">{c.listRef}</div>
                      </td>
                      <td className="py-2.5 ps-3">{c.matchedName}</td>
                      <td className="py-2.5 ps-3"><Badge tone="ink">{t(`sources.${c.listSource}`)}</Badge></td>
                      <td className="py-2.5 ps-3">{t(`entryType.${c.entryType}`)}</td>
                      <td className="py-2.5 ps-3">{c.countries.length ? c.countries.map((x) => countryName(x)).join(", ") : "—"}</td>
                      <td className="py-2.5 ps-3 text-end">
                        <span className="ltr-nums">{pct(c.score)}</span>
                        {c.aboveThreshold && <Badge tone="red" className="ms-2">{t("check.aboveThreshold")}</Badge>}
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            )}
          </CardBody>
        </Card>
      )}
    </div>
  );
}
