"use client";

import { Suspense, useState } from "react";
import Link from "next/link";
import { useRouter, useSearchParams } from "next/navigation";
import { useTranslations } from "next-intl";
import { ArrowLeft, MailCheck, Send, ShieldCheck } from "lucide-react";
import { Button, ErrorNote, Input, Label } from "@/components/ui/primitives";
import { authApi } from "@/lib/api/endpoints";
import { errorMessage } from "@/lib/api/client";
import { AuthHeading, AuthLayout } from "../_components/auth-layout";

/**
 * Verification needs an explicit click: mail scanners that prefetch links
 * must not be able to consume the single-use token.
 */
function VerifyEmail() {
  const t = useTranslations("auth");
  const router = useRouter();
  const params = useSearchParams();
  const token = params.get("token") ?? "";
  const [email, setEmail] = useState(params.get("email") ?? "");
  const [resent, setResent] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  const run = async (fn: () => Promise<void>) => {
    setBusy(true);
    setError(null);
    try {
      await fn();
    } catch (e) {
      setError(errorMessage(e));
    } finally {
      setBusy(false);
    }
  };

  if (token) {
    return (
      <div className="space-y-5">
        <div className="flex h-11 w-11 items-center justify-center rounded-xl bg-jade-500/10 text-jade-400"><ShieldCheck className="h-5 w-5" aria-hidden /></div>
        <AuthHeading title={t("verify.confirmTitle")} description={t("verify.confirmDescription")} />
        <ErrorNote message={error} />
        <Button className="w-full" size="lg" loading={busy} onClick={() => run(async () => {
          await authApi.verifyEmail(token);
          router.replace("/login?verified=1");
        })}>
          <MailCheck className="h-4 w-4" aria-hidden /> {t("verify.confirm")}
        </Button>
        {error && <p className="text-center text-xs text-muted"><Link href="/verify-email" className="text-jade-400 hover:underline">{t("links.sendNewVerification")}</Link></p>}
      </div>
    );
  }

  return resent ? (
    <div className="space-y-5">
      <AuthHeading title={t("verify.sentTitle")} description={t.rich("verify.sentDescription", { email: resent, strong: (chunks) => <span dir="ltr" className="font-medium text-foreground">{chunks}</span> })} />
      <Button asChild variant="secondary" className="w-full"><Link href="/login">{t("links.backToSignIn")}</Link></Button>
    </div>
  ) : (
    <form onSubmit={(e) => { e.preventDefault(); void run(async () => { await authApi.resendVerification(email.trim()); setResent(email.trim()); }); }} className="space-y-5">
      <AuthHeading title={t("verify.title")} description={t("verify.description")} />
      <div>
        <Label htmlFor="email">{t("fields.workEmail")}</Label>
        <Input id="email" type="email" dir="ltr" autoComplete="username" required value={email} onChange={(e) => setEmail(e.target.value)} />
      </div>
      <ErrorNote message={error} />
      <Button type="submit" className="w-full" size="lg" loading={busy} disabled={!email.trim()}><Send className="h-4 w-4 rtl:-scale-x-100" aria-hidden /> {t("verify.submit")}</Button>
      <p className="text-center text-xs text-muted"><Link href="/login" className="inline-flex items-center gap-1 text-jade-400 hover:underline"><ArrowLeft className="h-3 w-3 rtl:rotate-180" aria-hidden /> {t("links.backToSignIn")}</Link></p>
    </form>
  );
}

export default function VerifyEmailPage() {
  return (
    <AuthLayout>
      <Suspense>
        <VerifyEmail />
      </Suspense>
    </AuthLayout>
  );
}
