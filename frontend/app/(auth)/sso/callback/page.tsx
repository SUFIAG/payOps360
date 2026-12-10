"use client";

import { Suspense, useEffect, useRef, useState } from "react";
import Link from "next/link";
import { useRouter, useSearchParams } from "next/navigation";
import { useTranslations } from "next-intl";
import { ErrorNote } from "@/components/ui/primitives";
import { ssoAuthApi } from "@/lib/api/sso";
import type { AuthResponse } from "@/types/api";
import { AuthHeading, AuthLayout } from "../../_components/auth-layout";
import { SignInContinuation, safeNext } from "../../_components/sign-in-continuation";
import { SSO_NEXT_KEY, ssoErrorMessage } from "../../_components/sso-error";

function readNext(): string {
  try {
    const value = sessionStorage.getItem(SSO_NEXT_KEY);
    sessionStorage.removeItem(SSO_NEXT_KEY);
    return safeNext(value);
  } catch {
    return safeNext(null);
  }
}

/**
 * The identity provider redirects here with ?code&state (or ?error). The code is exchanged
 * once, with the po_sso cookie that binds the attempt to this browser; the answer is the
 * same as password login, so the rest of the sign-in is shared with the login page.
 */
function SsoCallback() {
  const t = useTranslations("auth.sso");
  const tl = useTranslations("auth.links");
  const params = useSearchParams();
  const router = useRouter();
  const [outcome, setOutcome] = useState<AuthResponse | null>(null);
  const [next, setNext] = useState("/dashboard");
  const [step, setStep] = useState("pending");
  // An ?error from the identity provider, or a missing code/state, fails before any request.
  const [error, setError] = useState<string | null>(() => {
    if (params.get("error")) {
      const detail = params.get("error_description");
      return detail ? t("errors.provider", { detail: detail.slice(0, 300) }) : t("errors.providerGeneric");
    }
    return params.get("saml") || (params.get("code") && params.get("state")) ? null : t("errors.missingCode");
  });
  const started = useRef(false);

  useEffect(() => {
    // Exchange once: React Strict Mode runs effects twice and the code is single-use.
    if (started.current) return;
    started.current = true;
    const code = params.get("code");
    const state = params.get("state");
    // Drop code and state from the address bar and history.
    window.history.replaceState(null, "", window.location.pathname);
    const saml = params.get("saml");
    if (error || (!saml && (!code || !state))) {
      readNext();
      return;
    }
    // SAML: the API's assertion consumer hands over a one-time code in ?saml.
    (saml ? ssoAuthApi.samlComplete(saml) : ssoAuthApi.callback(code!, state!)).then(
      (res) => { setNext(readNext()); setOutcome(res); },
      (e) => { readNext(); setError(ssoErrorMessage(e, (k) => t(k))); },
    );
  }, [params, t, error]);

  return (
    <AuthLayout stepKey={outcome ? step : error ? "error" : "pending"}>
      {outcome ? (
        <SignInContinuation
          auth={outcome}
          next={next}
          onStepChange={setStep}
          onRestart={() => router.replace("/login?sso=1")}
        />
      ) : error ? (
        <div className="space-y-5">
          <AuthHeading title={t("callbackFailedTitle")} />
          <ErrorNote message={error} />
          <div className="flex flex-col gap-2 text-center text-sm">
            <Link href="/login?sso=1" className="font-medium text-jade-400 hover:underline">{t("tryAgain")}</Link>
            <Link href="/login" className="text-muted hover:text-foreground">{tl("backToSignIn")}</Link>
          </div>
        </div>
      ) : (
        <div className="space-y-3">
          <AuthHeading title={t("callbackTitle")} />
          <p role="status" className="text-sm text-muted">{t("completing")}</p>
        </div>
      )}
    </AuthLayout>
  );
}

export default function SsoCallbackPage() {
  return (
    <Suspense>
      <SsoCallback />
    </Suspense>
  );
}
