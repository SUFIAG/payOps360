"use client";

import { useEffect, useRef, useState } from "react";
import { useTranslations } from "next-intl";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { CheckCircle2, Download, FileText, FileUp, Loader2, Upload, X, XCircle } from "lucide-react";
import { providersApi, reconciliationApi } from "@/lib/api/endpoints";
import { notify } from "@/lib/toast";
import { cn, formatNumber, formatPercent } from "@/lib/utils";
import { Button, ErrorNote, Label, Select } from "@/components/ui/primitives";
import { Dialog, DialogClose, DialogContent } from "@/components/ui/dialog";
import { BatchStatusBadge, isActive } from "./shared";
import type { SettlementBatch } from "@/types/api";

const MAX_BYTES = 10 * 1024 * 1024;

/** Upload a provider settlement CSV, then follow the asynchronous matching run. */
export function UploadSettlementDialog() {
  const t = useTranslations("reconciliation.upload");
  const tc = useTranslations("common.actions");
  const qc = useQueryClient();
  const [open, setOpen] = useState(false);
  const [provider, setProvider] = useState("");
  const [file, setFile] = useState<File | null>(null);
  const [invalid, setInvalid] = useState<string | null>(null);
  const [batchRef, setBatchRef] = useState<string | null>(null);
  const [dragging, setDragging] = useState(false);
  const fileInput = useRef<HTMLInputElement>(null);

  const providers = useQuery({ queryKey: ["providers"], queryFn: providersApi.list, enabled: open });
  const selected = provider || providers.data?.[0]?.code || "";

  const upload = useMutation({
    mutationFn: () => reconciliationApi.upload(selected, file as File),
    onSuccess: (batch) => {
      setBatchRef(batch.reference);
      qc.invalidateQueries({ queryKey: ["recon", "batches"] });
      notify.success(t("started"));
    },
    onError: (e) => notify.error(e),
  });
  const sample = useMutation({
    mutationFn: () => reconciliationApi.sampleCsv(selected),
    onSuccess: () => notify.success(t("sampleDone")),
    onError: (e) => notify.error(e),
  });

  const progress = useQuery({
    queryKey: ["recon", "batch", batchRef],
    queryFn: () => reconciliationApi.batch(batchRef as string),
    enabled: !!batchRef,
    refetchInterval: (q) => {
      const data = q.state.data;
      if (data && !isActive(data.status)) {
        return false;
      }
      return 1500;
    },
  });
  const batch = progress.data ?? upload.data;
  const done = !!batch && !isActive(batch.status);

  // Refresh KPIs, batches and the exception queue once matching finishes.
  const finished = done && batch ? batch.reference + batch.status : null;
  useEffect(() => {
    if (finished) {
      qc.invalidateQueries({ queryKey: ["recon", "summary"] });
      qc.invalidateQueries({ queryKey: ["recon", "trend"] });
      qc.invalidateQueries({ queryKey: ["recon", "batches"] });
      qc.invalidateQueries({ queryKey: ["recon", "exceptions"] });
    }
  }, [finished, qc]);

  const clearFile = () => {
    setFile(null);
    if (fileInput.current) fileInput.current.value = "";
  };

  const reset = () => {
    clearFile();
    setInvalid(null);
    setBatchRef(null);
    upload.reset();
    sample.reset();
  };

  /** File-type and size check; returns the error text or null. */
  const check = (f: File | null) => {
    if (!f) return t("invalid.file");
    if (!/\.(csv|txt)$/i.test(f.name)) return t("invalid.type");
    if (f.size > MAX_BYTES) return t("invalid.size");
    return null;
  };

  const pick = (f: File | null) => {
    setFile(f);
    setInvalid(f ? check(f) : null);
  };

  const submit = (e: React.FormEvent) => {
    e.preventDefault();
    if (!selected) return setInvalid(t("invalid.provider"));
    const problem = check(file);
    if (problem) return setInvalid(problem);
    setInvalid(null);
    upload.mutate();
  };

  return (
    <Dialog open={open} onOpenChange={(o) => { setOpen(o); if (!o) reset(); }}>
      <Button onClick={() => setOpen(true)}><Upload className="h-4 w-4" aria-hidden /> {t("button")}</Button>
      <DialogContent title={t("title")} description={t("description")}>
        {batch ? (
          <BatchProgress batch={batch} onAnother={reset} />
        ) : (
          <form onSubmit={submit} className="space-y-4">
            <div>
              <Label htmlFor="recon-provider">{t("provider")}</Label>
              <Select id="recon-provider" className="w-full" value={selected} onChange={(e) => setProvider(e.target.value)}>
                {providers.data?.map((p) => <option key={p.code} value={p.code}>{p.name}</option>)}
              </Select>
            </div>
            <div>
              <Label htmlFor="recon-file">{t("file")}</Label>
              <div
                onDragOver={(e) => { e.preventDefault(); setDragging(true); }}
                onDragLeave={() => setDragging(false)}
                onDrop={(e) => {
                  e.preventDefault();
                  setDragging(false);
                  const dropped = e.dataTransfer.files?.[0] ?? null;
                  if (dropped) pick(dropped);
                }}
                className={cn(
                  "relative flex flex-col items-center justify-center gap-1.5 rounded-lg border-2 border-dashed px-4 py-5 text-center transition-colors",
                  "focus-within:border-jade-500 focus-within:ring-2 focus-within:ring-jade-400/60",
                  dragging ? "border-jade-500 bg-jade-500/10" : "border-border",
                )}
              >
                <FileUp className="h-6 w-6 text-muted" aria-hidden />
                <p className="text-sm font-medium">{t("dropTitle")}</p>
                <p className="text-xs text-muted">
                  {t("dropOr")}{" "}
                  <label htmlFor="recon-file" className="cursor-pointer font-medium text-jade-400 underline-offset-2 hover:underline">
                    {t("browse")}
                  </label>
                </p>
                <p className="text-[11px] text-muted" id="recon-file-hint">{t("dropHint")}</p>
                <input
                  id="recon-file"
                  ref={fileInput}
                  type="file"
                  accept=".csv,.txt,text/csv,text/plain"
                  aria-describedby={invalid ? "recon-file-hint recon-file-error" : "recon-file-hint"}
                  aria-invalid={!!invalid}
                  onChange={(e) => pick(e.target.files?.[0] ?? null)}
                  className="sr-only"
                />
              </div>
              {file && (
                <div className="mt-2 flex items-center gap-2 rounded-md bg-surface-2/60 px-2.5 py-1.5 text-xs">
                  <FileText className="h-3.5 w-3.5 shrink-0 text-muted" aria-hidden />
                  <span className="min-w-0 flex-1 truncate">
                    {t("selected", { name: file.name, size: `${formatNumber(file.size / (1024 * 1024))} MB` })}
                  </span>
                  <button type="button" onClick={() => pick(null)} aria-label={t("removeFile")}
                    className="cursor-pointer rounded p-0.5 text-muted hover:text-foreground focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-jade-400/60">
                    <X className="h-3.5 w-3.5" aria-hidden />
                  </button>
                </div>
              )}
              <p className="mt-1.5 text-xs text-muted">
                {t("columns")} <span className="font-mono" dir="ltr">provider_reference, amount, currency, fee, fx_rate, settled_at, type</span>
              </p>
            </div>
            <div className="flex items-center justify-between gap-3 rounded-lg border border-dashed border-border px-3 py-2">
              <p className="text-xs text-muted">{t("sampleHint")}</p>
              <Button type="button" variant="secondary" size="sm" onClick={() => sample.mutate()} loading={sample.isPending} disabled={!selected}>
                <Download className="h-4 w-4" aria-hidden /> {t("sample")}
              </Button>
            </div>
            <div id="recon-file-error"><ErrorNote message={invalid} /></div>
            <div className="flex justify-end gap-2">
              <DialogClose asChild>
                <Button type="button" variant="ghost">{tc("cancel")}</Button>
              </DialogClose>
              <Button type="submit" loading={upload.isPending}><FileUp className="h-4 w-4" aria-hidden /> {t("import")}</Button>
            </div>
          </form>
        )}
      </DialogContent>
    </Dialog>
  );
}

function BatchProgress({ batch, onAnother }: { batch: SettlementBatch; onAnother: () => void }) {
  const t = useTranslations("reconciliation.upload.progress");
  const active = isActive(batch.status);
  return (
    <div className="space-y-4" aria-live="polite">
      <div className="flex items-center justify-between gap-3">
        <div className="min-w-0">
          <p className="font-mono text-xs text-muted" dir="ltr">{batch.reference}</p>
          <p className="truncate text-sm font-medium" dir="ltr">{batch.fileName}</p>
        </div>
        <BatchStatusBadge status={batch.status} />
      </div>
      <div>
        <div className="mb-1 flex justify-between text-xs text-muted">
          <span className="flex items-center gap-1.5">
            {active ? <Loader2 className="h-3.5 w-3.5 animate-spin" aria-hidden /> : batch.status === "FAILED" ? <XCircle className="h-3.5 w-3.5 text-danger" aria-hidden /> : <CheckCircle2 className="h-3.5 w-3.5 text-jade-400" aria-hidden />}
            {active ? t("matching") : batch.status === "FAILED" ? batch.errorMessage ?? t("failed") : t("complete")}
          </span>
          <span className="tabular-nums">{formatPercent(batch.progressPercent, 0)}</span>
        </div>
        <div className="h-2 overflow-hidden rounded-full bg-surface-2" role="progressbar" aria-label={t("label")}
          aria-valuenow={batch.progressPercent} aria-valuemin={0} aria-valuemax={100}>
          <div className="h-full rounded-full bg-jade-500 transition-all duration-500" style={{ width: `${batch.progressPercent}%` }} />
        </div>
      </div>
      <dl className="grid grid-cols-3 gap-3 text-center">
        <Stat label={t("lines")} value={formatNumber(batch.totalLines)} />
        <Stat label={t("matchRate")} value={formatPercent(batch.matchRate)} />
        <Stat label={t("exceptions")} value={active ? "…" : formatNumber(batch.exceptions)} />
      </dl>
      {batch.rejectedLines > 0 && (
        <div className="rounded-lg border border-warning/30 bg-warning/10 px-3 py-2 text-xs text-warning">
          <p className="font-medium">{t("rejected", { count: batch.rejectedLines })}</p>
          <ul className="mt-1 list-disc ps-4" dir="ltr">{batch.parseErrors.slice(0, 5).map((e) => <li key={e}>{e}</li>)}</ul>
        </div>
      )}
      <div className="flex justify-end gap-2">
        <Button type="button" variant="secondary" onClick={onAnother} disabled={active}>{t("another")}</Button>
        <DialogClose asChild>
          <Button type="button">{active ? t("background") : t("done")}</Button>
        </DialogClose>
      </div>
    </div>
  );
}

function Stat({ label, value }: { label: string; value: string }) {
  return (
    <div className="rounded-lg border border-border bg-surface-2/50 px-2 py-2">
      <dt className="text-[11px] uppercase tracking-wider text-muted">{label}</dt>
      <dd className="mt-0.5 font-display text-lg font-semibold tabular-nums">{value}</dd>
    </div>
  );
}
