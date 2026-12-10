"use client";

import { useMemo, useState } from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { useLocale, useTranslations } from "next-intl";
import { Building2, CalendarDays, Globe2, Languages } from "lucide-react";
import { accountApi, organizationApi } from "@/lib/api/endpoints";
import { usePermission } from "@/lib/auth/session";
import { savePreferences } from "@/lib/locale";
import { useRegion, intlLocale } from "@/lib/region";
import { notify } from "@/lib/toast";
import { Button, Card, CardBody, CardHeader, ErrorNote, Label, PageHeader, Select, Skeleton } from "@/components/ui/primitives";
import { errorMessage } from "@/lib/api/client";
import type { AppLocale, DisplayCalendar, RegionalProfile } from "@/types/api";

/** Common GCC and partner-market zones first; the full IANA list follows. */
const PREFERRED_ZONES = ["Asia/Riyadh", "Asia/Dubai", "Asia/Qatar", "Asia/Kuwait", "Asia/Bahrain", "Asia/Muscat", "Africa/Cairo", "Europe/London", "UTC"];
const CURRENCIES = ["SAR", "AED", "QAR", "KWD", "BHD", "OMR", "EGP", "USD", "EUR", "GBP"];

function allZones(): string[] {
  const intl = Intl as unknown as { supportedValuesOf?: (key: string) => string[] };
  const zones = intl.supportedValuesOf?.("timeZone") ?? [];
  return [...PREFERRED_ZONES, ...zones.filter((z) => !PREFERRED_ZONES.includes(z))];
}

export default function PreferencesPage() {
  const t = useTranslations("preferences");
  const profile = useQuery({ queryKey: ["preferences"], queryFn: accountApi.preferences });
  return (
    <div className="space-y-6">
      <PageHeader title={t("title")} subtitle={t("subtitle")} />
      {profile.isError && <ErrorNote message={errorMessage(profile.error)} />}
      {profile.data
        ? <PreferencesForm key={JSON.stringify(profile.data)} profile={profile.data} />
        : !profile.isError && <Skeleton className="h-64" />}
    </div>
  );
}

/** Form state starts from the loaded profile; the key above resets it when the profile changes. */
function PreferencesForm({ profile }: { profile: RegionalProfile }) {
  const t = useTranslations("preferences");
  const tc = useTranslations("common");
  const locale = useLocale();
  const canManageOrg = usePermission("USER_MANAGE");
  const queryClient = useQueryClient();

  const [language, setLanguage] = useState<"" | AppLocale>(profile.locale ?? "");
  const [calendar, setCalendar] = useState<DisplayCalendar>(profile.calendar);
  const [savingUser, setSavingUser] = useState(false);

  const [currency, setCurrency] = useState(profile.baseCurrency);
  const [zone, setZone] = useState(profile.timeZone);
  const [orgLocale, setOrgLocale] = useState<AppLocale>(profile.organizationDefaultLocale);
  const [savingOrg, setSavingOrg] = useState(false);

  const zones = useMemo(() => allZones(), []);
  const sample = useMemo(() => {
    const now = new Date();
    const fmt = (cal: DisplayCalendar) =>
      new Intl.DateTimeFormat(intlLocale({ locale: locale === "ar" ? "ar" : "en", calendar: cal }), { dateStyle: "full", timeZone: zone }).format(now);
    return { gregorian: fmt("GREGORIAN"), hijri: fmt("HIJRI") };
  }, [locale, zone]);

  const saveUser = async () => {
    setSavingUser(true);
    try {
      // Reloads the page in the chosen language.
      await savePreferences(language === "" ? null : language, calendar);
    } catch (e) {
      notify.error(e);
      setSavingUser(false);
    }
  };

  const saveOrg = async () => {
    setSavingOrg(true);
    try {
      const updated = await organizationApi.updateSettings(currency, zone, orgLocale);
      useRegion.getState().set({ baseCurrency: updated.baseCurrency, timeZone: updated.timeZone });
      queryClient.setQueryData(["preferences"], updated);
      await queryClient.invalidateQueries();
      notify.success(tc("toast.saved"));
    } catch (e) {
      notify.error(e);
    } finally {
      setSavingOrg(false);
    }
  };

  return (
    <>
      <Card>
        <CardHeader icon={<Languages className="h-4 w-4" aria-hidden />} title={t("personal.title")} subtitle={t("personal.subtitle")} />
        <CardBody className="grid gap-5 md:grid-cols-2">
          {(
            <>
              <div className="space-y-1.5">
                <Label htmlFor="pref-language">{t("personal.language")}</Label>
                <Select id="pref-language" value={language} onChange={(e) => setLanguage(e.target.value as "" | AppLocale)}>
                  <option value="">{t("personal.followOrganization", { language: t(`languages.${profile.organizationDefaultLocale}`) })}</option>
                  <option value="en" lang="en">English</option>
                  <option value="ar" lang="ar">العربية</option>
                </Select>
              </div>
              <fieldset className="space-y-1.5">
                <legend className="text-xs font-medium text-muted">{t("personal.calendar")}</legend>
                <div className="grid gap-2">
                  {(["GREGORIAN", "HIJRI"] as const).map((c) => (
                    <label key={c} className="flex cursor-pointer items-start gap-3 rounded-lg border border-border p-3 has-[:checked]:border-jade-500/60 has-[:checked]:bg-jade-500/5">
                      <input type="radio" name="calendar" value={c} checked={calendar === c} onChange={() => setCalendar(c)} className="mt-1 accent-jade-600" />
                      <span>
                        <span className="block text-sm font-medium">{t(`calendars.${c}`)}</span>
                        <span className="block text-xs text-muted">{c === "HIJRI" ? sample.hijri : sample.gregorian}</span>
                      </span>
                    </label>
                  ))}
                </div>
              </fieldset>
              <p className="flex items-center gap-2 text-xs text-muted md:col-span-2">
                <CalendarDays className="h-3.5 w-3.5" aria-hidden /> {t("personal.utcNote")}
              </p>
              <div className="md:col-span-2">
                <Button onClick={saveUser} loading={savingUser} data-testid="save-preferences">{tc("actions.save")}</Button>
              </div>
            </>
          )}
        </CardBody>
      </Card>

      <Card>
        <CardHeader icon={<Building2 className="h-4 w-4" aria-hidden />} title={t("organization.title")}
          subtitle={canManageOrg ? t("organization.subtitle") : t("organization.readOnly")} />
        <CardBody className="grid gap-5 md:grid-cols-3">
          {(
            <>
              <div className="space-y-1.5">
                <Label htmlFor="org-currency">{t("organization.currency")}</Label>
                <Select id="org-currency" value={currency} disabled={!canManageOrg} onChange={(e) => setCurrency(e.target.value)}>
                  {[...new Set([currency, ...CURRENCIES])].map((c) => <option key={c} value={c}>{c}</option>)}
                </Select>
                <p className="text-[11px] text-muted">{t("organization.currencyHint")}</p>
              </div>
              <div className="space-y-1.5">
                <Label htmlFor="org-zone">{t("organization.timeZone")}</Label>
                <Select id="org-zone" value={zone} disabled={!canManageOrg} onChange={(e) => setZone(e.target.value)} className="ltr-nums">
                  {zones.map((z) => <option key={z} value={z}>{z}</option>)}
                </Select>
              </div>
              <div className="space-y-1.5">
                <Label htmlFor="org-locale">{t("organization.defaultLanguage")}</Label>
                <Select id="org-locale" value={orgLocale} disabled={!canManageOrg} onChange={(e) => setOrgLocale(e.target.value as AppLocale)}>
                  <option value="en" lang="en">English</option>
                  <option value="ar" lang="ar">العربية</option>
                </Select>
              </div>
              {canManageOrg && (
                <div className="md:col-span-3">
                  <Button onClick={saveOrg} loading={savingOrg} variant="secondary">
                    <Globe2 className="h-4 w-4" aria-hidden />{t("organization.save")}
                  </Button>
                </div>
              )}
            </>
          )}
        </CardBody>
      </Card>
    </>
  );
}
