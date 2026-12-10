"use client";

import { useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useTranslations } from "next-intl";
import { Download, FileCode2, RefreshCw } from "lucide-react";
import { fxApi } from "@/lib/api/endpoints";
import { errorMessage } from "@/lib/api/client";
import { downloadCamt053, errorCode, fxAdminApi } from "@/lib/api/connectors-screening";
import { usePermission } from "@/lib/auth/session";
import { useRegion } from "@/lib/region";
import { notify } from "@/lib/toast";
import { formatDateTime } from "@/lib/utils";
import { Button, Card, CardBody, CardHeader, Input, Label } from "@/components/ui/primitives";

const MAX_DAYS = 31;
const DAY_MS = 86_400_000;

/** yyyy-mm-dd of a date in the browser's local calendar. */
function isoDay(d: Date) {
  const pad = (n: number) => String(n).padStart(2, "0");
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`;
}

/** Inclusive day count between two yyyy-mm-dd dates. */
function daysBetween(from: string, to: string) {
  return Math.round((Date.parse(`${to}T00:00:00Z`) - Date.parse(`${from}T00:00:00Z`)) / DAY_MS) + 1;
}

/** FX rate provenance with an admin refresh, plus the ISO 20022 camt.053 statement export. */
export function ReportingTools() {
  const t = useTranslations("analytics.reporting");
  const canRefresh = usePermission("USER_MANAGE");
  const queryClient = useQueryClient();
  const fx = useQuery({ queryKey: ["analytics", "fx"], queryFn: fxApi.table });

  const refresh = useMutation({
    mutationFn: fxAdminApi.refresh,
    onSuccess: (table) => {
      queryClient.setQueryData(["analytics", "fx"], table);
      useRegion.getState().set({ usdRates: table.rates });
      notify.success(t("fx.refreshed"));
    },
    onError: (e) => notify.error(e),
  });

  const today = new Date();
  const [from, setFrom] = useState(isoDay(new Date(today.getFullYear(), today.getMonth(), 1)));
  const [to, setTo] = useState(isoDay(today));
  const [currency, setCurrency] = useState("");
  const [exporting, setExporting] = useState(false);

  const span = from && to ? daysBetween(from, to) : 0;
  const rangeError = !from || !to ? t("camt.errors.required") : span < 1 ? t("camt.errors.order") : span > MAX_DAYS ? t("camt.errors.tooLong", { max: MAX_DAYS }) : null;
  const currencyError = currency && !/^[A-Za-z]{3}$/.test(currency) ? t("camt.errors.ISO_CURRENCY_INVALID") : null;

  const exportStatement = async (e: React.FormEvent) => {
    e.preventDefault();
    if (rangeError || currencyError) return;
    setExporting(true);
    try {
      await downloadCamt053(from, to, currency.toUpperCase() || undefined);
    } catch (err) {
      const code = errorCode(err);
      const key = `camt.errors.${code}`;
      if (code && t.has(key)) notify.error(new Error(t(key, { max: MAX_DAYS })));
      else notify.error(new Error(errorMessage(err)));
    } finally {
      setExporting(false);
    }
  };

  const table = fx.data;
  const source = table?.source && table.source !== "BUILT_IN" ? table.source : null;

  return (
    <Card>
      <CardHeader icon={<FileCode2 className="h-4 w-4" aria-hidden />} title={t("title")} subtitle={t("subtitle")} />
      <CardBody className="grid gap-6 lg:grid-cols-2">
        <div>
          <h3 className="text-sm font-medium">{t("fx.title")}</h3>
          <p className="mt-1 text-sm text-muted">
            {!table ? t("fx.loading") : t("fx.asOf", {
              date: table.asOf ? formatDateTime(table.asOf) : t("fx.builtInDate"),
              source: source ?? t("fx.builtIn"),
            })}
          </p>
          <p className="mt-1 text-xs text-muted">{t("fx.indicative")}</p>
          {canRefresh && (
            <Button className="mt-3" size="sm" variant="secondary" onClick={() => refresh.mutate()} loading={refresh.isPending}>
              <RefreshCw className="h-3.5 w-3.5" aria-hidden />{t("fx.refresh")}
            </Button>
          )}
        </div>

        <form onSubmit={exportStatement} noValidate>
          <h3 className="text-sm font-medium">{t("camt.title")}</h3>
          <p className="mt-1 text-xs text-muted">{t("camt.hint", { max: MAX_DAYS })}</p>
          <div className="mt-3 grid gap-3 sm:grid-cols-3">
            <div>
              <Label htmlFor="camt-from">{t("camt.from")}</Label>
              <Input id="camt-from" type="date" value={from} onChange={(e) => setFrom(e.target.value)} required aria-invalid={!!rangeError} dir="ltr" />
            </div>
            <div>
              <Label htmlFor="camt-to">{t("camt.to")}</Label>
              <Input id="camt-to" type="date" value={to} onChange={(e) => setTo(e.target.value)} required aria-invalid={!!rangeError} dir="ltr" />
            </div>
            <div>
              <Label htmlFor="camt-ccy">{t("camt.currency")}</Label>
              <Input id="camt-ccy" value={currency} onChange={(e) => setCurrency(e.target.value)} maxLength={3} placeholder={t("camt.allCurrencies")}
                aria-invalid={!!currencyError} dir="ltr" />
            </div>
          </div>
          {(rangeError || currencyError) && <p role="alert" className="mt-2 text-xs text-danger">{rangeError ?? currencyError}</p>}
          <Button type="submit" className="mt-3" size="sm" loading={exporting} disabled={!!rangeError || !!currencyError || exporting}>
            <Download className="h-3.5 w-3.5" aria-hidden />{t("camt.download")}
          </Button>
        </form>
      </CardBody>
    </Card>
  );
}
