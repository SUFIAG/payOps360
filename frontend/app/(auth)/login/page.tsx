"use client";

import { Suspense, useState } from "react";
import Link from "next/link";
import { useSearchParams } from "next/navigation";
import { useTranslations } from "next-intl";
import { KeyRound, Lock } from "lucide-react";
import { Button, ErrorNote, Input, Label } from "@/components/ui/primitives";
import { authApi } from "@/lib/api/endpoints";
import { ssoAuthApi } from "@/lib/api/sso";
import { ApiRequestError, errorMessage } from "@/lib/api/client";
import type { AuthResponse } from "@/types/api";
import { AuthHeading, AuthLayout, useAuthConfig } from "../_components/auth-layout";
import { SignInContinuation, safeNext } from "../_components/sign-in-continuation";
import { SSO_NEXT_KEY, ssoErrorMessage } from "../_components/sso-error";

function LoginFlow() {
  const t = useTranslations("auth");
  const params = useSearchParams();
  const next = safeNext(params.get("next"));
  const notice = params.get("reset") ? t("login.noticeReset")
    : params.get("verified") ? t("login.noticeVerified") : null;
  const config = useAuthConfig();
  const [email, setEmail] = useState(params.get("email") ?? "");
  const [password, setPassword] = useState("");
  const [outcome, setOutcome] = useState<AuthResponse | null>(null);
  const [step, setStep] = useState("credentials");
  const [error, setError] = useState<string | null>(null);
  const [unverified, setUnverified] = useState(false);
  const [busy, setBusy] = useState(false);
  const [mode, setMode] = useState<"password" | "sso">(params.get("sso") ? "sso" : "password");
  const [ssoRequired, setSsoRequired] = useState(false);
  const ts = useTranslations("auth.sso");

  const switchMode = (m: "password" | "sso") => {
    setMode(m);
    setError(null);
    setUnverified(false);
    setSsoRequired(false);
  };

  const startSso = async () => {
    setBusy(true);
    setError(null);
    try {
      const { authorizationUrl } = await ssoAuthApi.start(email);
      try {
        sessionStorage.setItem(SSO_NEXT_KEY, next);
      } catch {
        // storage unavailable: the callback falls back to the dashboard
      }
      window.location.assign(authorizationUrl);
    } catch (e) {
      setError(ssoErrorMessage(e, (k) => ts(k)));
      setBusy(false);
    }
  };

  const submitCredentials = async () => {
    setBusy(true);
    setError(null);
    setUnverified(false);
    try {
      const res = await authApi.login(email, password);
      setPassword("");
      setOutcome(res);
    } catch (e) {
      if (e instanceof ApiRequestError && e.error.code === "SSO_REQUIRED") {
        setPassword("");
        setMode("sso");
        setSsoRequired(true);
        setError(null);
        return;
      }
      setUnverified(e instanceof ApiRequestError && e.error.code === "EMAIL_NOT_VERIFIED");
      setError(errorMessage(e));
    } finally {
      setBusy(false);
    }
  };

  return (
    <AuthLayout stepKey={outcome ? step : "credentials"}>
      {outcome ? (
        <SignInContinuation
          auth={outcome}
          next={next}
          onStepChange={setStep}
          onRestart={() => { setOutcome(null); setStep("credentials"); setError(null); }}
        />
      ) : mode === "sso" ? (
        <form onSubmit={(e) => { e.preventDefault(); void startSso(); }} className="space-y-5">
          <AuthHeading title={ts("title")} description={ts("description")} />
          {ssoRequired && <p role="status" className="rounded-lg border border-brass-400/30 bg-brass-400/10 px-3 py-2 text-sm text-brass-400">{ts("required")}</p>}
          <div>
            <Label htmlFor="sso-email">{t("fields.workEmail")}</Label>
            <Input id="sso-email" type="email" dir="ltr" autoComplete="username" required value={email} onChange={(e) => setEmail(e.target.value)} />
          </div>
          <ErrorNote message={error} />
          <Button type="submit" className="w-full" size="lg" loading={busy}><KeyRound className="h-4 w-4" aria-hidden /> {ts("submit")}</Button>
          <p className="text-center text-xs text-muted">{ts("redirectNote")}</p>
          <p className="border-t border-border pt-4 text-center text-sm">
            <button type="button" onClick={() => switchMode("password")} className="cursor-pointer font-medium text-jade-400 hover:underline">{ts("usePassword")}</button>
          </p>
        </form>
      ) : (
        <form onSubmit={(e) => { e.preventDefault(); void submitCredentials(); }} className="space-y-5">
          <AuthHeading title={t("login.title")} description={t("login.description")} />
          {notice && <p role="status" className="rounded-lg border border-jade-500/30 bg-jade-500/10 px-3 py-2 text-sm text-jade-400">{notice}</p>}
          <div>
            <Label htmlFor="email">{t("fields.workEmail")}</Label>
            <Input id="email" type="email" dir="ltr" autoComplete="username" required value={email} onChange={(e) => setEmail(e.target.value)} />
          </div>
          <div>
            <div className="flex items-baseline justify-between">
              <Label htmlFor="password">{t("fields.password")}</Label>
              <Link href="/forgot-password" className="mb-1.5 text-xs text-jade-400 hover:underline">{t("login.forgotPassword")}</Link>
            </div>
            <Input id="password" type="password" dir="ltr" autoComplete="current-password" required value={password} onChange={(e) => setPassword(e.target.value)} />
          </div>
          <ErrorNote message={error} />
          {unverified && (
            <p className="text-xs text-muted">
              {t("login.noEmail")} <Link href={`/verify-email?email=${encodeURIComponent(email)}`} className="text-jade-400 hover:underline">{t("links.sendNewVerification")}</Link>
            </p>
          )}
          <Button type="submit" className="w-full" size="lg" loading={busy}><Lock className="h-4 w-4" aria-hidden /> {t("login.submit")}</Button>
          <Button type="button" variant="secondary" className="w-full" onClick={() => switchMode("sso")}><KeyRound className="h-4 w-4" aria-hidden /> {ts("switch")}</Button>
          <p className="text-center text-xs text-muted">{t("login.provisioning")}</p>
          {config.data?.selfSignupEnabled && (
            <p className="border-t border-border pt-4 text-center text-sm text-muted">
              {t("login.newHere")} <Link href="/signup" className="font-medium text-jade-400 hover:underline">{t("login.createOrganization")}</Link>
            </p>
          )}
        </form>
      )}
    </AuthLayout>
  );
}

export default function LoginPage() {
  return (
    <Suspense>
      <LoginFlow />
    </Suspense>
  );
}
