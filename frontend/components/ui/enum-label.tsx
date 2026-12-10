"use client";

import { useTranslations } from "next-intl";
import { humanize } from "@/lib/utils";

/**
 * Translated label of a backend enum value, from common.enums.<group>.<VALUE>, with the
 * humanised value as fallback. Groups: paymentStatus, severity, health, status, role,
 * method, risk, providerType, incidentStatus, alertStatus, userStatus.
 */
export function useEnumLabel() {
  const t = useTranslations("common.enums");
  return (group: string, value?: string | null) => {
    if (!value) return "";
    const key = `${group}.${value}`;
    return t.has(key) ? t(key) : humanize(value);
  };
}
