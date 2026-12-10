"use client";

import { useState } from "react";
import Link from "next/link";
import { useRouter } from "next/navigation";
import { useMutation, useQuery } from "@tanstack/react-query";
import { useTranslations } from "next-intl";
import { ArrowLeft } from "lucide-react";
import { providersApi } from "@/lib/api/endpoints";
import { schedulesApi } from "@/lib/api/schedules";
import { usePermission } from "@/lib/auth/session";
import { notify } from "@/lib/toast";
import { formatDateTime } from "@/lib/utils";
import { Button, Card, CardBody, CardHeader, ErrorNote, Input, PageHeader, Select } from "@/components/ui/primitives";
import { FREQUENCIES, MONTHS, WEEKDAYS, monthName, useScheduleError, weekdayName } from "@/components/schedules/schedule-ui";
import { Field } from "@/components/phase5/ui";
import type { DayOfWeek, MonthName, PaymentMethod, ScheduleFrequency, ScheduleRule } from "@/types/api";

// Schedules carry no card data, so card payments are not offered.
const METHODS: PaymentMethod[] = ["BANK_TRANSFER", "REAL_TIME_PAYMENT", "DIGITAL_WALLET"];

export default function NewSchedulePage() {
  const t = useTranslations("schedules.form");
  const tf = useTranslations("schedules.frequency");
  const tp = useTranslations("schedules.preview");
  const router = useRouter();
  const scheduleError = useScheduleError();
  const canManage = usePermission("SCHEDULE_MANAGE");
  const providers = useQuery({ queryKey: ["providers"], queryFn: providersApi.list });
  const today = new Date().toISOString().slice(0, 10);
  const [f, setF] = useState({
    name: "", amount: "", currency: "SAR", method: "BANK_TRANSFER" as PaymentMethod, providerCode: "", customerRef: "", description: "", country: "",
    frequency: "MONTHLY" as ScheduleFrequency, dayOfWeek: "SUNDAY" as DayOfWeek, dayOfMonth: "1", monthOfYear: "JANUARY" as MonthName,
    startDate: today, timeOfDay: "09:00", ends: "never" as "never" | "date" | "count", endDate: "", maxOccurrences: "",
  });
  const rule: ScheduleRule = {
    frequency: f.frequency, startDate: f.startDate, timeOfDay: f.timeOfDay,
    dayOfWeek: f.frequency === "WEEKLY" ? f.dayOfWeek : null,
    dayOfMonth: f.frequency === "MONTHLY" || f.frequency === "YEARLY" ? Number(f.dayOfMonth) : null,
    monthOfYear: f.frequency === "YEARLY" ? f.monthOfYear : null,
    endDate: f.frequency !== "ONCE" && f.ends === "date" ? f.endDate || null : null,
  };
  const max = f.frequency !== "ONCE" && f.ends === "count" && f.maxOccurrences ? Number(f.maxOccurrences) : undefined;
  const preview = useQuery({
    queryKey: ["schedules", "preview", rule, max],
    queryFn: () => schedulesApi.preview(rule, max),
    enabled: !!f.startDate && /^\d{2}:\d{2}$/.test(f.timeOfDay),
    retry: false,
  });
  const create = useMutation({
    mutationFn: () => schedulesApi.create({
      name: f.name, amount: Number(f.amount), currency: f.currency, method: f.method, providerCode: f.providerCode, customerRef: f.customerRef,
      description: f.description || undefined, country: f.country || undefined, rule, maxOccurrences: max,
    }),
    onSuccess: (s) => { notify.success(t("created", { name: s.name })); router.push(`/schedules/${s.id}`); },
    onError: (e) => notify.error(new Error(scheduleError(e))),
  });
  const set = (k: keyof typeof f) => (e: React.ChangeEvent<HTMLInputElement | HTMLSelectElement>) => setF({ ...f, [k]: e.target.value });
  if (!canManage) return <ErrorNote message={t("noPermission")} />;
  return (
    <div className="space-y-5">
      <Link href="/schedules" className="inline-flex items-center gap-1 text-sm text-muted hover:text-foreground"><ArrowLeft className="h-4 w-4 rtl:rotate-180" aria-hidden /> {t("back")}</Link>
      <PageHeader title={t("title")} subtitle={t("subtitle")} />
      <form className="grid gap-5 lg:grid-cols-3" onSubmit={(e) => { e.preventDefault(); create.mutate(); }}>
        <div className="space-y-5 lg:col-span-2">
          <Card><CardHeader title={t("payment")} /><CardBody className="grid gap-4 sm:grid-cols-2">
            <Field label={t("name")} htmlFor="s-name"><Input id="s-name" required maxLength={140} placeholder={t("namePlaceholder")} value={f.name} onChange={set("name")} /></Field>
            <Field label={t("provider")} htmlFor="s-prov" hint={providers.data?.length === 0 ? t("noProviders") : undefined}>
              <Select id="s-prov" required value={f.providerCode} onChange={set("providerCode")}>
                <option value="">{t("providerPlaceholder")}</option>
                {providers.data?.map((p) => <option key={p.code} value={p.code}>{p.name}</option>)}
              </Select>
            </Field>
            <Field label={t("amount")} htmlFor="s-amt"><Input id="s-amt" required type="number" min="0.01" step="0.01" value={f.amount} onChange={set("amount")} /></Field>
            <Field label={t("currency")} htmlFor="s-cur"><Input id="s-cur" required maxLength={3} dir="ltr" value={f.currency} onChange={(e) => setF({ ...f, currency: e.target.value.toUpperCase() })} /></Field>
            <Field label={t("method")} htmlFor="s-met"><Select id="s-met" value={f.method} onChange={set("method")}>{METHODS.map((m) => <option key={m} value={m}>{m}</option>)}</Select></Field>
            <Field label={t("customerRef")} htmlFor="s-cus"><Input id="s-cus" required maxLength={100} dir="ltr" value={f.customerRef} onChange={set("customerRef")} /></Field>
            <Field label={t("description")} htmlFor="s-desc"><Input id="s-desc" maxLength={500} value={f.description} onChange={set("description")} /></Field>
            <Field label={t("country")} htmlFor="s-cty" hint={t("countryHint")}><Input id="s-cty" maxLength={2} dir="ltr" value={f.country} onChange={(e) => setF({ ...f, country: e.target.value.toUpperCase() })} /></Field>
          </CardBody></Card>
          <Card><CardHeader title={t("timing")} /><CardBody className="grid gap-4 sm:grid-cols-2">
            <Field label={t("frequency")} htmlFor="s-freq"><Select id="s-freq" value={f.frequency} onChange={set("frequency")}>{FREQUENCIES.map((x) => <option key={x} value={x}>{tf(x)}</option>)}</Select></Field>
            <Field label={f.frequency === "ONCE" ? t("date") : t("startDate")} htmlFor="s-start"><Input id="s-start" type="date" required value={f.startDate} onChange={set("startDate")} /></Field>
            {f.frequency === "WEEKLY" && <Field label={t("dayOfWeek")} htmlFor="s-dow"><Select id="s-dow" value={f.dayOfWeek} onChange={set("dayOfWeek")}>{WEEKDAYS.map((d) => <option key={d} value={d}>{weekdayName(d)}</option>)}</Select></Field>}
            {f.frequency === "YEARLY" && <Field label={t("monthOfYear")} htmlFor="s-moy"><Select id="s-moy" value={f.monthOfYear} onChange={set("monthOfYear")}>{MONTHS.map((m) => <option key={m} value={m}>{monthName(m)}</option>)}</Select></Field>}
            {(f.frequency === "MONTHLY" || f.frequency === "YEARLY") && <Field label={t("dayOfMonth")} htmlFor="s-dom" hint={t("dayOfMonthHint")}><Input id="s-dom" type="number" min={1} max={31} value={f.dayOfMonth} onChange={set("dayOfMonth")} /></Field>}
            <Field label={t("timeOfDay")} htmlFor="s-time" hint={t("timeZoneHint")}><Input id="s-time" type="time" required value={f.timeOfDay} onChange={set("timeOfDay")} /></Field>
            {f.frequency !== "ONCE" && <>
              <Field label={t("ends")} htmlFor="s-ends"><Select id="s-ends" value={f.ends} onChange={set("ends")}><option value="never">{t("endsNever")}</option><option value="date">{t("endsOn")}</option><option value="count">{t("endsAfter")}</option></Select></Field>
              {f.ends === "date" && <Field label={t("endDate")} htmlFor="s-end"><Input id="s-end" type="date" required value={f.endDate} onChange={set("endDate")} /></Field>}
              {f.ends === "count" && <Field label={t("maxOccurrences")} htmlFor="s-max"><Input id="s-max" type="number" min={1} required value={f.maxOccurrences} onChange={set("maxOccurrences")} /></Field>}
            </>}
          </CardBody></Card>
          <div className="flex justify-end"><Button type="submit" loading={create.isPending}>{t("submit")}</Button></div>
        </div>
        <Card className="h-fit"><CardHeader title={tp("title")} subtitle={tp("hint")} /><CardBody>
          {preview.isFetching ? <p className="text-sm text-muted">{tp("loading")}</p>
            : preview.isError ? <p className="text-sm text-muted">{tp("incomplete")}</p>
            : preview.data?.occurrences.length ? <ol className="list-decimal space-y-1 ps-5 text-sm">{preview.data.occurrences.map((o) => <li key={o}>{formatDateTime(o)}</li>)}</ol>
            : <p className="text-sm text-muted">{tp("empty")}</p>}
        </CardBody></Card>
      </form>
    </div>
  );
}
