"use client";

import { Suspense, useState } from "react";
import Link from "next/link";
import { useRouter, useSearchParams } from "next/navigation";
import { useTranslations } from "next-intl";
import { KeyRound } from "lucide-react";
import { Button, ErrorNote, Input, Label } from "@/components/ui/primitives";
import { authApi } from "@/lib/api/endpoints";
import { errorMessage } from "@/lib/api/client";
import { AuthHeading, AuthLayout, useAuthConfig } from "../_components/auth-layout";
import { PasswordStrength, isPasswordAcceptable } from "../_components/password-strength";

function ResetPasswordForm() {
  const t = useTranslations("auth");
  const router = useRouter();
  const token = useSearchParams().get("token") ?? "";
  const minLength = useAuthConfig().data?.passwordMinLength;
  const [password, setPassword] = useState("");
  const [confirm, setConfirm] = useState("");
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  if (!token) {
    return (
      <div className="space-y-5">
        <AuthHeading title={t("reset.missingTitle")} description={t("reset.missingDescription")} />
        <Button asChild className="w-full"><Link href="/forgot-password">{t("reset.requestNewLink")}</Link></Button>
      </div>
    );
  }

  const mismatch = confirm.length > 0 && confirm !== password;
  const valid = isPasswordAcceptable(password, { minLength }) && password === confirm;

  const submit = async () => {
    setBusy(true);
    setError(null);
    try {
      await authApi.resetPassword(token, password);
      setPassword("");
      setConfirm("");
      router.replace("/login?reset=1");
    } catch (e) {
      setError(errorMessage(e));
    } finally {
      setBusy(false);
    }
  };

  return (
    <form onSubmit={(e) => { e.preventDefault(); void submit(); }} className="space-y-5">
      <AuthHeading title={t("reset.title")} description={t("reset.description")} />
      <div>
        <Label htmlFor="password">{t("fields.newPassword")}</Label>
        <Input id="password" type="password" dir="ltr" autoComplete="new-password" required autoFocus value={password} onChange={(e) => setPassword(e.target.value)} />
      </div>
      <PasswordStrength password={password} minLength={minLength} />
      <div>
        <Label htmlFor="confirm">{t("fields.confirmPassword")}</Label>
        <Input id="confirm" type="password" dir="ltr" autoComplete="new-password" required value={confirm} onChange={(e) => setConfirm(e.target.value)} aria-invalid={mismatch} aria-describedby={mismatch ? "confirm-error" : undefined} />
        {mismatch && <p id="confirm-error" className="mt-1 text-xs text-danger">{t("fields.passwordMismatch")}</p>}
      </div>
      <ErrorNote message={error} />
      <Button type="submit" className="w-full" size="lg" loading={busy} disabled={!valid}><KeyRound className="h-4 w-4" aria-hidden /> {t("reset.submit")}</Button>
      <p className="text-center text-xs text-muted">{t("reset.expired")} <Link href="/forgot-password" className="text-jade-400 hover:underline">{t("reset.requestNewOne")}</Link></p>
    </form>
  );
}

export default function ResetPasswordPage() {
  return (
    <AuthLayout>
      <Suspense>
        <ResetPasswordForm />
      </Suspense>
    </AuthLayout>
  );
}
