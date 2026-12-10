"use client";

import Link from "next/link";
import { useTranslations } from "next-intl";
import { AuthHeading, AuthLayout } from "../../_components/auth-layout";

/**
 * Neutral landing page for SSO start on a domain without SSO. The API answers known and
 * unknown domains identically, so which domains use SSO is never revealed before this page.
 */
export default function SsoContinuePage() {
  const t = useTranslations("auth.sso");
  return (
    <AuthLayout stepKey="error">
      <div className="space-y-5">
        <AuthHeading title={t("continueTitle")} description={t("continueBody")} />
        <div className="flex flex-col gap-2 text-center text-sm">
          <Link href="/login" className="font-medium text-jade-400 hover:underline">{t("usePassword")}</Link>
          <Link href="/login?sso=1" className="text-muted hover:text-foreground">{t("tryAgain")}</Link>
        </div>
      </div>
    </AuthLayout>
  );
}
