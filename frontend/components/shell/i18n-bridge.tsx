"use client";

import { useEffect } from "react";
import { useLocale, useTranslations } from "next-intl";
import { registerTranslators } from "@/lib/i18n-runtime";
import { useRegion } from "@/lib/region";

/** Makes the active translations and locale available to non-React helpers. */
export function I18nBridge() {
  const errors = useTranslations("errors");
  const common = useTranslations("common");
  const locale = useLocale();
  // Registered during render so the first error message of the page is already translated.
  registerTranslators({
    errors: { has: (k) => errors.has(k), t: (k) => errors(k) },
    common: { has: (k) => common.has(k), t: (k) => common(k) },
  });
  if (useRegion.getState().locale !== locale) useRegion.setState({ locale: locale === "ar" ? "ar" : "en" });
  useEffect(() => {
    document.documentElement.lang = locale;
  }, [locale]);
  return null;
}
