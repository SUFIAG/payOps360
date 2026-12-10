"use client";

import { Suspense, useState } from "react";
import { useRouter, useSearchParams } from "next/navigation";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useTranslations } from "next-intl";
import { QRCodeSVG } from "qrcode.react";
import {
  AlertTriangle, Check, CheckCircle2, Copy, Download, KeyRound, Laptop, LogOut, MonitorSmartphone, RefreshCw, ShieldCheck,
  ShieldOff, Smartphone, X,
} from "lucide-react";
import {
  Badge, Button, Card, CardBody, CardHeader, Empty, ErrorNote, Input, Label, PageHeader, Skeleton,
} from "@/components/ui/primitives";
import { confirmAction } from "@/components/ui/confirm";
import { notify } from "@/lib/toast";
import { accountApi } from "@/lib/api/endpoints";
import { errorMessage, refreshSession } from "@/lib/api/client";
import { useSession } from "@/lib/auth/session";
import { cn, formatDateTime, timeAgo } from "@/lib/utils";
import type { MfaEnrollment, Session } from "@/types/api";

// ------------------------------------------------------------------ helpers
/** Rotates the session first so the new access token reflects the change (e.g. password-change flag cleared). */
async function refreshUser() {
  await refreshSession();
  const me = await accountApi.me();
  useSession.getState().setUser(me.user, me.organizationName);
}

function useCopy() {
  const [copied, setCopied] = useState<string | null>(null);
  const copy = async (key: string, value: string, toast?: string) => {
    try {
      await navigator.clipboard.writeText(value);
      setCopied(key);
      if (toast) notify.success(toast);
      setTimeout(() => setCopied((c) => (c === key ? null : c)), 1800);
    } catch {
      setCopied(null);
    }
  };
  return { copied, copy };
}

const sanitizeCode = (v: string) => v.replace(/\D/g, "").slice(0, 6);

function CodeInput({ id, value, onChange, label }: { id: string; value: string; onChange: (v: string) => void; label?: string }) {
  const t = useTranslations("security.code");
  return (
    <div>
      <Label htmlFor={id}>{label ?? t("label")}</Label>
      <Input
        id={id}
        dir="ltr"
        value={value}
        onChange={(e) => onChange(sanitizeCode(e.target.value))}
        inputMode="numeric"
        autoComplete="one-time-code"
        pattern="\d{6}"
        maxLength={6}
        placeholder={t("placeholder")}
        aria-describedby={`${id}-hint`}
        className="text-start font-mono tracking-[0.4em]"
        required
      />
      <p id={`${id}-hint`} className="sr-only">{t("hint")}</p>
    </div>
  );
}

// ------------------------------------------------------------------ password
const RULES: { key: string; test: (pw: string, confirm: string) => boolean }[] = [
  { key: "length", test: (p) => p.length >= 12 },
  { key: "upper", test: (p) => /[A-Z]/.test(p) },
  { key: "lower", test: (p) => /[a-z]/.test(p) },
  { key: "digit", test: (p) => /\d/.test(p) },
  { key: "special", test: (p) => /[^A-Za-z0-9]/.test(p) },
  { key: "match", test: (p, c) => p.length > 0 && p === c },
];

function PasswordCard({ onChanged }: { onChanged: () => void }) {
  const t = useTranslations("security.password");
  const [current, setCurrent] = useState("");
  const [next, setNext] = useState("");
  const [confirm, setConfirm] = useState("");
  const [done, setDone] = useState(false);
  const results = RULES.map((r) => ({ key: r.key, ok: r.test(next, confirm) }));
  const valid = results.every((r) => r.ok) && current.length > 0;

  const mutation = useMutation({
    mutationFn: async () => {
      await accountApi.changePassword(current, next);
      await refreshUser();
    },
    onSuccess: () => {
      setCurrent("");
      setNext("");
      setConfirm("");
      setDone(true);
      notify.success(t("updated"));
      onChanged();
    },
  });

  return (
    <Card>
      <CardHeader title={t("title")} subtitle={t("subtitle")} icon={<KeyRound className="h-4 w-4" />} />
      <CardBody>
        <form
          className="space-y-4"
          onSubmit={(e) => {
            e.preventDefault();
            setDone(false);
            if (valid) mutation.mutate();
          }}
        >
          <div>
            <Label htmlFor="pw-current">{t("current")}</Label>
            <Input id="pw-current" type="password" dir="ltr" autoComplete="current-password" value={current} onChange={(e) => setCurrent(e.target.value)} required />
          </div>
          <div className="grid gap-4 sm:grid-cols-2">
            <div>
              <Label htmlFor="pw-new">{t("new")}</Label>
              <Input id="pw-new" type="password" dir="ltr" autoComplete="new-password" value={next} onChange={(e) => setNext(e.target.value)} aria-describedby="pw-rules" required />
            </div>
            <div>
              <Label htmlFor="pw-confirm">{t("confirm")}</Label>
              <Input id="pw-confirm" type="password" dir="ltr" autoComplete="new-password" value={confirm} onChange={(e) => setConfirm(e.target.value)} required />
            </div>
          </div>
          <ul id="pw-rules" className="grid gap-1.5 sm:grid-cols-2" aria-label={t("requirements")}>
            {results.map((r) => (
              <li key={r.key} className={cn("flex items-center gap-2 text-xs", r.ok ? "text-jade-400" : "text-muted")}>
                {r.ok ? <Check className="h-3.5 w-3.5" aria-hidden /> : <X className="h-3.5 w-3.5" aria-hidden />}
                <span>{t(`rules.${r.key}`)}</span>
                <span className="sr-only">{r.ok ? t("met") : t("notMet")}</span>
              </li>
            ))}
          </ul>
          <ErrorNote message={mutation.isError ? errorMessage(mutation.error) : null} />
          {done && (
            <p role="status" className="flex items-center gap-2 rounded-lg border border-jade-500/30 bg-jade-500/10 px-3 py-2 text-sm text-jade-400">
              <CheckCircle2 className="h-4 w-4" aria-hidden /> {t("updated")}
            </p>
          )}
          <Button type="submit" disabled={!valid} loading={mutation.isPending}>{t("submit")}</Button>
        </form>
      </CardBody>
    </Card>
  );
}

// ------------------------------------------------------------------ recovery codes
function RecoveryCodes({ codes, onAcknowledge }: { codes: string[]; onAcknowledge: () => void }) {
  const t = useTranslations("security.recovery");
  const { copied, copy } = useCopy();
  const [saved, setSaved] = useState(false);
  const text = codes.join("\n");

  const download = () => {
    const blob = new Blob([`${t("fileHeader")}\n${t("fileGenerated", { date: new Date().toISOString() })}\n\n${text}\n`], { type: "text/plain" });
    const url = URL.createObjectURL(blob);
    const a = document.createElement("a");
    a.href = url;
    a.download = "payops360-recovery-codes.txt";
    a.click();
    URL.revokeObjectURL(url);
  };

  return (
    <div className="space-y-4">
      <div className="flex items-start gap-2 rounded-lg border border-warning/30 bg-warning/10 px-3 py-2 text-sm text-warning">
        <AlertTriangle className="mt-0.5 h-4 w-4 shrink-0" aria-hidden />
        <span>{t("warning")}</span>
      </div>
      <ol dir="ltr" aria-label={t("listLabel")} className="grid grid-cols-2 gap-2 rounded-xl border border-border bg-surface-2 p-4 font-mono text-sm">
        {codes.map((c) => <li key={c} className="tracking-wider">{c}</li>)}
      </ol>
      <div className="flex flex-wrap gap-2">
        <Button type="button" variant="secondary" size="sm" onClick={() => copy("codes", text, t("copiedToast"))}>
          {copied === "codes" ? <Check className="h-3.5 w-3.5" aria-hidden /> : <Copy className="h-3.5 w-3.5" aria-hidden />}
          {copied === "codes" ? t("copied") : t("copy")}
        </Button>
        <Button type="button" variant="secondary" size="sm" onClick={download}>
          <Download className="h-3.5 w-3.5" aria-hidden /> {t("download")}
        </Button>
      </div>
      <label className="flex cursor-pointer items-center gap-2 text-sm">
        <input type="checkbox" checked={saved} onChange={(e) => setSaved(e.target.checked)} className="h-4 w-4 accent-jade-500" />
        {t("saved")}
      </label>
      <Button type="button" disabled={!saved} onClick={onAcknowledge}>{t("done")}</Button>
    </div>
  );
}

// ------------------------------------------------------------------ MFA
function Enrollment({ enrollment, onCancel, onConfirmed }: { enrollment: MfaEnrollment; onCancel: () => void; onConfirmed: (codes: string[]) => void }) {
  const t = useTranslations("security.mfa");
  const [code, setCode] = useState("");
  const [emailCode, setEmailCode] = useState("");
  const needsEmailCode = !!enrollment.emailCodeRequired;
  const { copied, copy } = useCopy();
  const grouped = enrollment.secret.replace(/\s/g, "").match(/.{1,4}/g)?.join(" ") ?? enrollment.secret;
  const confirm = useMutation({
    mutationFn: () => accountApi.confirmMfa(code, needsEmailCode ? emailCode : undefined),
    onSuccess: (r) => {
      notify.success(t("enabledToast"));
      onConfirmed(r.recoveryCodes);
    },
  });

  return (
    <div className="space-y-5">
      <ol className="list-decimal space-y-1 ps-5 text-sm text-muted">
        <li>{t("steps.scan")}</li>
        <li>{t("steps.manual")}</li>
        <li>{t("steps.confirm")}</li>
      </ol>
      <div className="flex flex-col gap-5 sm:flex-row sm:items-center">
        <div className="w-fit rounded-xl bg-white p-3">
          <QRCodeSVG value={enrollment.otpauthUri} size={168} level="M" title={t("qrTitle")} role="img" aria-label={t("qrTitle")} />
        </div>
        <div className="min-w-0 flex-1 space-y-2">
          <Label htmlFor="mfa-secret">{t("setupKey")}</Label>
          <div className="flex items-center gap-2">
            <code id="mfa-secret" dir="ltr" className="min-w-0 flex-1 break-all rounded-lg border border-border bg-surface-2 px-3 py-2 text-start font-mono text-sm tracking-wider">{grouped}</code>
            <Button type="button" variant="secondary" size="icon" aria-label={t("copySetupKey")} onClick={() => copy("secret", enrollment.secret, t("setupKeyCopied"))}>
              {copied === "secret" ? <Check className="h-4 w-4 text-jade-400" aria-hidden /> : <Copy className="h-4 w-4" aria-hidden />}
            </Button>
          </div>
        </div>
      </div>
      <form
        className="space-y-3"
        onSubmit={(e) => {
          e.preventDefault();
          if (code.length === 6) confirm.mutate();
        }}
      >
        {needsEmailCode && (
          <div className="max-w-xs">
            <Label htmlFor="mfa-email-code">{t("emailCode")}</Label>
            <p className="mb-1 text-xs text-muted">{t("emailCodeHint")}</p>
            <Input id="mfa-email-code" dir="ltr" autoComplete="off" placeholder="ABCD-EFGH" maxLength={9} value={emailCode}
              onChange={(e) => setEmailCode(e.target.value.toUpperCase())} className="font-mono tracking-widest" />
          </div>
        )}
        <div className="max-w-xs"><CodeInput id="mfa-confirm" value={code} onChange={setCode} /></div>
        <ErrorNote message={confirm.isError ? errorMessage(confirm.error) : null} />
        <div className="flex gap-2">
          <Button type="submit" disabled={code.length !== 6 || (needsEmailCode && emailCode.replace(/[^A-Z0-9]/g, "").length < 8)} loading={confirm.isPending}>{t("verify")}</Button>
          <Button type="button" variant="ghost" onClick={onCancel}>{t("cancel")}</Button>
        </div>
      </form>
    </div>
  );
}

type MfaView = { kind: "idle" } | { kind: "enrolling"; enrollment: MfaEnrollment } | { kind: "codes"; codes: string[] };

function MfaCard() {
  const t = useTranslations("security.mfa");
  const tc = useTranslations("security.code");
  const user = useSession((s) => s.user);
  const [view, setView] = useState<MfaView>({ kind: "idle" });
  const [startPw, setStartPw] = useState("");
  const [regenCode, setRegenCode] = useState("");
  const [disablePw, setDisablePw] = useState("");
  const [disableCode, setDisableCode] = useState("");

  const start = useMutation({ mutationFn: () => accountApi.startMfa(startPw || undefined), onSuccess: (enrollment) => { setStartPw(""); setView({ kind: "enrolling", enrollment }); } });
  const regenerate = useMutation({
    mutationFn: () => accountApi.regenerateRecoveryCodes(regenCode),
    onSuccess: (r) => {
      setRegenCode("");
      notify.success(t("regenerate.toast"));
      setView({ kind: "codes", codes: r.recoveryCodes });
    },
  });
  const disable = useMutation({
    mutationFn: async () => {
      await accountApi.disableMfa(disablePw, disableCode);
      await refreshUser();
    },
    onSuccess: () => {
      setDisablePw("");
      setDisableCode("");
      notify.success(t("disable.toast"));
    },
  });

  const acknowledge = () => {
    setView({ kind: "idle" });
    void refreshUser();
  };

  const enabled = !!user?.mfaEnabled;

  return (
    <Card>
      <CardHeader
        title={t("title")}
        subtitle={t("subtitle")}
        icon={<Smartphone className="h-4 w-4" />}
        actions={<Badge tone={enabled ? "green" : "amber"} dot>{enabled ? t("enabled") : t("disabled")}</Badge>}
      />
      <CardBody>
        {view.kind === "codes" ? (
          <RecoveryCodes codes={view.codes} onAcknowledge={acknowledge} />
        ) : view.kind === "enrolling" ? (
          <Enrollment
            enrollment={view.enrollment}
            onCancel={() => setView({ kind: "idle" })}
            onConfirmed={(codes) => setView({ kind: "codes", codes })}
          />
        ) : !enabled ? (
          <div className="space-y-4">
            <p className="text-sm text-muted">{t("intro")}</p>
            <form className="space-y-3" onSubmit={(e) => { e.preventDefault(); start.mutate(); }}>
              <div className="max-w-xs">
                <Label htmlFor="mfa-start-pw">{t("startPassword")}</Label>
                <p className="mb-1 text-xs text-muted">{t("startPasswordHint")}</p>
                <Input id="mfa-start-pw" type="password" dir="ltr" autoComplete="current-password" value={startPw} onChange={(e) => setStartPw(e.target.value)} />
              </div>
              <ErrorNote message={start.isError ? errorMessage(start.error) : null} />
              <Button type="submit" loading={start.isPending}>
                <ShieldCheck className="h-4 w-4" aria-hidden /> {t("enable")}
              </Button>
            </form>
          </div>
        ) : (
          <div className="grid gap-6 lg:grid-cols-2">
            <form
              className="space-y-3"
              onSubmit={async (e) => {
                e.preventDefault();
                if (regenCode.length !== 6) return;
                const ok = await confirmAction({ title: t("regenerate.confirmTitle"), description: t("regenerate.confirmBody"), confirmLabel: t("regenerate.submit"), tone: "danger" });
                if (ok) regenerate.mutate();
              }}
            >
              <div>
                <h4 className="flex items-center gap-2 text-sm font-medium"><RefreshCw className="h-4 w-4 text-jade-400" aria-hidden /> {t("regenerate.title")}</h4>
                <p className="mt-1 text-xs text-muted">{t("regenerate.hint")}</p>
              </div>
              <CodeInput id="mfa-regen" value={regenCode} onChange={setRegenCode} label={tc("authenticator")} />
              <ErrorNote message={regenerate.isError ? errorMessage(regenerate.error) : null} />
              <Button type="submit" variant="secondary" disabled={regenCode.length !== 6} loading={regenerate.isPending}>{t("regenerate.submit")}</Button>
            </form>
            <form
              className="space-y-3 lg:border-s lg:border-border lg:ps-6"
              onSubmit={async (e) => {
                e.preventDefault();
                if (!disablePw || disableCode.length !== 6) return;
                const ok = await confirmAction({ title: t("disable.confirmTitle"), description: t("disable.confirmBody"), confirmLabel: t("disable.submit"), tone: "danger" });
                if (ok) disable.mutate();
              }}
            >
              <div>
                <h4 className="flex items-center gap-2 text-sm font-medium text-danger"><ShieldOff className="h-4 w-4" aria-hidden /> {t("disable.title")}</h4>
                <p className="mt-1 text-xs text-muted">{t("disable.hint")}</p>
              </div>
              <div>
                <Label htmlFor="mfa-disable-pw">{t("disable.password")}</Label>
                <Input id="mfa-disable-pw" type="password" dir="ltr" autoComplete="current-password" value={disablePw} onChange={(e) => setDisablePw(e.target.value)} required />
              </div>
              <CodeInput id="mfa-disable-code" value={disableCode} onChange={setDisableCode} label={tc("authenticator")} />
              <ErrorNote message={disable.isError ? errorMessage(disable.error) : null} />
              <Button type="submit" variant="danger" disabled={!disablePw || disableCode.length !== 6} loading={disable.isPending}>{t("disable.submit")}</Button>
            </form>
          </div>
        )}
      </CardBody>
    </Card>
  );
}

// ------------------------------------------------------------------ sessions
function describeAgent(ua?: string): { browser: string | null; os: string; mobile: boolean } {
  if (!ua) return { browser: null, os: "", mobile: false };
  const browser =
    /Edg\//.test(ua) ? "Edge" : /OPR\/|Opera/.test(ua) ? "Opera" : /Firefox\//.test(ua) ? "Firefox"
      : /Chrome\//.test(ua) ? "Chrome" : /Safari\//.test(ua) ? "Safari" : /curl|PostmanRuntime|okhttp|python/i.test(ua) ? "@api" : "@browser";
  const os =
    /Windows/.test(ua) ? "Windows" : /iPhone|iPad|iOS/.test(ua) ? "iOS" : /Android/.test(ua) ? "Android"
      : /Mac OS X|Macintosh/.test(ua) ? "macOS" : /Linux/.test(ua) ? "Linux" : "";
  return { browser, os, mobile: /Mobile|iPhone|Android/.test(ua) };
}

function SessionsCard() {
  const t = useTranslations("security.sessions");
  const qc = useQueryClient();
  const sessions = useQuery({ queryKey: ["account", "sessions"], queryFn: accountApi.sessions });
  const revoke = useMutation({
    mutationFn: (id: string) => accountApi.revokeSession(id),
    onSuccess: () => {
      notify.success(t("revoked"));
      return qc.invalidateQueries({ queryKey: ["account", "sessions"] });
    },
    onError: (e) => notify.error(e),
  });

  const agentLabel = (ua?: string) => {
    const a = describeAgent(ua);
    if (!a.browser) return t("agent.unknown");
    const browser = a.browser === "@api" ? t("agent.apiClient") : a.browser === "@browser" ? t("agent.browser") : a.browser;
    return a.os ? t("agent.on", { browser, os: a.os }) : browser;
  };

  const requestRevoke = async (id: string, device: string) => {
    const ok = await confirmAction({ title: t("confirmTitle"), description: t("confirmBody", { device }), confirmLabel: t("revoke"), tone: "danger" });
    if (ok) revoke.mutate(id);
  };

  const sorted: Session[] = [...(sessions.data ?? [])].sort((a, b) => Number(b.current) - Number(a.current) || b.lastUsedAt.localeCompare(a.lastUsedAt));

  return (
    <Card>
      <CardHeader title={t("title")} subtitle={t("subtitle")} icon={<MonitorSmartphone className="h-4 w-4" />} />
      <CardBody className="space-y-3">
        <ErrorNote message={sessions.isError ? errorMessage(sessions.error) : null} />
        {sessions.isLoading && [0, 1, 2].map((i) => <Skeleton key={i} className="h-16" />)}
        {sessions.isSuccess && sorted.length === 0 && <Empty title={t("empty")} />}
        <ul className="space-y-2" aria-label={t("listLabel")}>
          {sorted.map((s) => {
            const label = agentLabel(s.userAgent);
            const Icon = describeAgent(s.userAgent).mobile ? Smartphone : Laptop;
            return (
              <li key={s.id} className={cn("flex flex-wrap items-center gap-3 rounded-xl border p-3", s.current ? "border-jade-500/40 bg-jade-500/5" : "border-border bg-surface-2/50")}>
                <span className="flex h-9 w-9 items-center justify-center rounded-lg bg-surface-2 text-muted"><Icon className="h-4 w-4" aria-hidden /></span>
                <div className="min-w-0 flex-1">
                  <p className="flex flex-wrap items-center gap-2 text-sm font-medium">
                    <span title={s.userAgent} dir="auto">{label}</span>
                    {s.current && <Badge tone="jade">{t("thisDevice")}</Badge>}
                  </p>
                  <p className="text-xs text-muted">
                    {s.ipAddress ? <span dir="ltr" className="font-mono">{s.ipAddress}</span> : <span>{t("unknownIp")}</span>}
                    {" · "}{t("signedIn", { date: formatDateTime(s.createdAt) })}
                    {" · "}{t("lastActive", { time: timeAgo(s.lastUsedAt) })}
                  </p>
                </div>
                {!s.current && (
                  <Button
                    variant="secondary"
                    size="sm"
                    onClick={() => void requestRevoke(s.id, label)}
                    loading={revoke.isPending && revoke.variables === s.id}
                    aria-label={t("revokeLabel", { device: label })}
                  >
                    <LogOut className="h-3.5 w-3.5 rtl:-scale-x-100" aria-hidden /> {t("revoke")}
                  </Button>
                )}
              </li>
            );
          })}
        </ul>
      </CardBody>
    </Card>
  );
}

// ------------------------------------------------------------------ page
function SecurityContent() {
  const t = useTranslations("security");
  const params = useSearchParams();
  const router = useRouter();
  const user = useSession((s) => s.user);
  const [changed, setChanged] = useState(false);
  const required = !!user?.mustChangePassword || (params.get("required") === "1" && !changed);

  return (
    <>
      <PageHeader title={t("title")} subtitle={user ? t("signedInAs", { email: `${String.fromCharCode(0x2068)}${user.email}${String.fromCharCode(0x2069)}` }) : t("subtitle")} />
      {required && (
        <div role="alert" className="mb-6 flex items-start gap-3 rounded-2xl border border-warning/40 bg-warning/10 p-4">
          <AlertTriangle className="mt-0.5 h-5 w-5 shrink-0 text-warning" aria-hidden />
          <div>
            <p className="font-display font-semibold text-warning">{t("required.title")}</p>
            <p className="text-sm text-muted">{t("required.body")}</p>
          </div>
        </div>
      )}
      <div className="grid gap-6 xl:grid-cols-2">
        <div className="space-y-6">
          <PasswordCard
            onChanged={() => {
              setChanged(true);
              if (params.get("required")) router.replace("/settings/security");
            }}
          />
          <SessionsCard />
        </div>
        <MfaCard />
      </div>
    </>
  );
}

export default function SecurityPage() {
  return (
    <Suspense fallback={<div className="space-y-4"><Skeleton className="h-10 w-64" /><Skeleton className="h-80" /></div>}>
      <SecurityContent />
    </Suspense>
  );
}
