"use client";

import { useEffect, useRef, useState } from "react";
import { useRouter } from "next/navigation";
import { QRCodeSVG } from "qrcode.react";
import { useTranslations } from "next-intl";
import { ArrowLeft, Copy, KeyRound } from "lucide-react";
import { Button, ErrorNote, Input, Label } from "@/components/ui/primitives";
import { authApi } from "@/lib/api/endpoints";
import { errorMessage } from "@/lib/api/client";
import { useSession } from "@/lib/auth/session";
import { notify } from "@/lib/toast";
import type { AuthResponse, MfaEnrollment } from "@/types/api";
import { AuthHeading } from "./auth-layout";

type Step = "pending" | "mfa" | "enroll" | "recovery";

const DEFAULT_NEXT = "/dashboard";
const PROBE_ORIGIN = "https://payops.invalid";

/**
 * Returns a same-origin path to continue to after sign-in, or the dashboard.
 * Browsers treat "\" like "/" and drop tabs and newlines, so "/\evil.com" would
 * leave the site. The value is parsed as a URL and accepted only if it stays
 * on our origin.
 */
export function safeNext(next: string | null) {
  if (!next || !next.startsWith("/") || /[\\\u0000-\u001f\u007f]/.test(next)) return DEFAULT_NEXT;
  try {
    const url = new URL(next, PROBE_ORIGIN);
    if (url.origin !== PROBE_ORIGIN) return DEFAULT_NEXT;
    return url.pathname + url.search + url.hash;
  } catch {
    return DEFAULT_NEXT;
  }
}

/**
 * Everything after a successful password step: TOTP verification, MFA
 * enrolment (when the organisation requires it), one-time display of recovery
 * codes, then the redirect into the console. Used by login and invitation acceptance.
 */
export function SignInContinuation({ auth, next, onRestart, onStepChange }: {
  auth: AuthResponse; next: string; onRestart: () => void; onStepChange?: (step: string) => void;
}) {
  const t = useTranslations("auth.mfa");
  const tc = useTranslations("common");
  const router = useRouter();
  const [step, setStepState] = useState<Step>("pending");
  const [code, setCode] = useState("");
  const [emailCode, setEmailCode] = useState("");
  const [useRecovery, setUseRecovery] = useState(false);
  const [enrollment, setEnrollment] = useState<MfaEnrollment | null>(null);
  const [recoveryCodes, setRecoveryCodes] = useState<string[]>([]);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const started = useRef(false);

  const setStep = (s: Step) => {
    setStepState(s);
    onStepChange?.(s);
  };

  const finish = (res: AuthResponse) => {
    useSession.getState().signIn(res);
    if (res.recoveryCodes?.length) {
      setRecoveryCodes(res.recoveryCodes);
      setStep("recovery");
      return;
    }
    router.replace(res.user?.mustChangePassword ? "/settings/security?required=1" : next);
  };

  // Runs once per outcome; the ref guards against React Strict Mode's double effect.
  useEffect(() => {
    if (started.current) return;
    started.current = true;
    (async () => {
      if (auth.status === "AUTHENTICATED") return finish(auth);
      if (auth.mfaEnrollmentRequired) {
        try {
          setEnrollment(await authApi.startEnrollment(auth.challengeToken ?? ""));
        } catch (e) {
          setError(errorMessage(e));
        }
        setStep("enroll");
      } else {
        setStep("mfa");
      }
    })();
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [auth]);

  const submitCode = async () => {
    setBusy(true);
    setError(null);
    try {
      const challenge = auth.challengeToken ?? "";
      const res = step === "enroll" ? await authApi.confirmEnrollment(challenge, code, emailCode || undefined) : await authApi.verifyMfa(challenge, code);
      setCode("");
      finish(res);
    } catch (e) {
      setError(errorMessage(e));
    } finally {
      setBusy(false);
    }
  };

  if (step === "pending") {
    return <p role="status" className="text-sm text-muted">{t("signingIn")}</p>;
  }

  if (step === "recovery") {
    return (
      <div className="space-y-5">
        <AuthHeading title={t("recoveryTitle")} description={t("recoveryDescription")} />
        <div role="list" aria-label={t("recoveryCodesLabel")} dir="ltr" className="grid grid-cols-2 gap-2 rounded-xl border border-border bg-surface-2 p-4 font-mono text-sm">
          {recoveryCodes.map((c) => <span role="listitem" key={c}>{c}</span>)}
        </div>
        <Button variant="secondary" className="w-full" onClick={() => navigator.clipboard.writeText(recoveryCodes.join("\n")).then(() => notify.success(tc("toast.copied")), (e) => notify.error(e))}>
          <Copy className="h-4 w-4" aria-hidden /> {t("copyCodes")}
        </Button>
        <Button className="w-full" onClick={() => router.replace(next)}>{t("storedSafely")}</Button>
      </div>
    );
  }

  return (
    <form onSubmit={(e) => { e.preventDefault(); void submitCode(); }} className="space-y-5">
      <AuthHeading
        title={step === "enroll" ? t("enrollTitle") : t("verifyTitle")}
        description={step === "enroll" ? t("enrollDescription") : useRecovery ? t("recoveryPrompt") : t("codePrompt")}
      />
      {step === "enroll" && enrollment && (
        <div className="flex flex-col items-center gap-3">
          <div className="rounded-xl bg-white p-3"><QRCodeSVG value={enrollment.otpauthUri} size={168} role="img" aria-label={t("qrLabel")} /></div>
          <code dir="ltr" aria-label={t("secretLabel")} className="break-all text-center font-mono text-xs text-muted">{enrollment.secret.match(/.{1,4}/g)?.join(" ")}</code>
        </div>
      )}
      {step === "enroll" && enrollment?.emailCodeRequired && (
        <div>
          <Label htmlFor="emailCode">{t("emailCode")}</Label>
          <p className="mb-2 text-xs text-muted">{t("emailCodeHint")}</p>
          <Input
            id="emailCode"
            dir="ltr"
            autoComplete="off"
            placeholder="ABCD-EFGH"
            maxLength={9}
            value={emailCode}
            onChange={(e) => setEmailCode(e.target.value.toUpperCase())}
            className="text-center font-mono text-lg tracking-[0.3em]"
          />
        </div>
      )}
      <div>
        <Label htmlFor="code">{useRecovery ? t("recoveryCode") : t("verificationCode")}</Label>
        <Input
          id="code"
          autoFocus
          dir="ltr"
          autoComplete="one-time-code"
          inputMode={useRecovery ? "text" : "numeric"}
          placeholder={useRecovery ? "xxxxx-xxxxx" : "123456"}
          maxLength={useRecovery ? 11 : 6}
          value={code}
          onChange={(e) => setCode(useRecovery ? e.target.value : e.target.value.replace(/\D/g, ""))}
          className="text-center font-mono text-lg tracking-[0.4em]"
        />
      </div>
      <ErrorNote message={error} />
      <Button type="submit" className="w-full" size="lg" loading={busy} disabled={code.length < 6 || (step === "enroll" && !!enrollment?.emailCodeRequired && emailCode.replace(/[^A-Z0-9]/g, "").length < 8)}><KeyRound className="h-4 w-4" aria-hidden /> {t("verify")}</Button>
      <div className="flex justify-between text-xs">
        <button type="button" onClick={onRestart} className="inline-flex cursor-pointer items-center gap-1 text-muted hover:text-foreground"><ArrowLeft className="h-3 w-3 rtl:rotate-180" aria-hidden /> {t("back")}</button>
        {step === "mfa" && (
          <button type="button" onClick={() => { setUseRecovery(!useRecovery); setCode(""); }} className="text-jade-400 hover:underline cursor-pointer">
            {useRecovery ? t("useAuthenticator") : t("useRecovery")}
          </button>
        )}
      </div>
    </form>
  );
}
