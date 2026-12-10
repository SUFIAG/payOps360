"use client";

import { useState } from "react";
import Link from "next/link";
import { useTranslations } from "next-intl";
import { ArrowLeft, MailCheck, Send } from "lucide-react";
import { Button, ErrorNote, Input, Label } from "@/components/ui/primitives";
import { authApi } from "@/lib/api/endpoints";
import { errorMessage } from "@/lib/api/client";
import { AuthHeading, AuthLayout } from "../_components/auth-layout";

export default function ForgotPasswordPage() {
  const t = useTranslations("auth");
  const [email, setEmail] = useState("");
  const [sentTo, setSentTo] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  const submit = async () => {
    setBusy(true);
    setError(null);
    try {
      await authApi.forgotPassword(email.trim());
      setSentTo(email.trim());
    } catch (e) {
      setError(errorMessage(e));
    } finally {
      setBusy(false);
    }
  };

  return (
    <AuthLayout stepKey={sentTo ? "sent" : "form"}>
      {sentTo ? (
        <div className="space-y-5">
          <div className="flex h-11 w-11 items-center justify-center rounded-xl bg-jade-500/10 text-jade-400"><MailCheck className="h-5 w-5" aria-hidden /></div>
          <AuthHeading
            title={t("forgot.sentTitle")}
            description={t.rich("forgot.sentDescription", { email: sentTo, strong: (chunks) => <span dir="ltr" className="font-medium text-foreground">{chunks}</span> })}
          />
          <p className="text-xs text-muted">{t("forgot.notReceived")}</p>
          <div className="flex gap-2">
            <Button variant="secondary" className="flex-1" onClick={() => setSentTo(null)}>{t("forgot.tryAgain")}</Button>
            <Button asChild className="flex-1"><Link href="/login">{t("links.backToSignIn")}</Link></Button>
          </div>
        </div>
      ) : (
        <form onSubmit={(e) => { e.preventDefault(); void submit(); }} className="space-y-5">
          <AuthHeading title={t("forgot.title")} description={t("forgot.description")} />
          <div>
            <Label htmlFor="email">{t("fields.workEmail")}</Label>
            <Input id="email" type="email" dir="ltr" autoComplete="username" required autoFocus value={email} onChange={(e) => setEmail(e.target.value)} />
          </div>
          <ErrorNote message={error} />
          <Button type="submit" className="w-full" size="lg" loading={busy} disabled={!email.trim()}><Send className="h-4 w-4 rtl:-scale-x-100" aria-hidden /> {t("forgot.submit")}</Button>
          <p className="text-center text-xs text-muted"><Link href="/login" className="inline-flex items-center gap-1 text-jade-400 hover:underline"><ArrowLeft className="h-3 w-3 rtl:rotate-180" aria-hidden /> {t("links.backToSignIn")}</Link></p>
        </form>
      )}
    </AuthLayout>
  );
}
