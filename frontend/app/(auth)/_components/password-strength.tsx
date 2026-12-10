"use client";

import { Check, X } from "lucide-react";
import { useTranslations } from "next-intl";
import { cn } from "@/lib/utils";

/**
 * Client-side mirror of the backend PasswordPolicy
 * (com.payops.identity.domain.PasswordPolicy). The server remains the
 * authority and additionally rejects reuse of recent passwords.
 */
const COMMON = [
  "password", "password1", "password123", "123456789012", "qwertyuiop", "letmein", "welcome", "admin",
  "administrator", "changeme", "iloveyou", "football", "monkey", "dragon", "sunshine", "princess", "passw0rd",
  "p@ssw0rd", "qwerty123", "abc123",
];

export interface PasswordContext { email?: string; fullName?: string; minLength?: number }
/** `key` is the message key under auth.password.rules. */
interface Rule { key: string; ok: boolean }

export function passwordRules(password: string, { email, fullName, minLength = 12 }: PasswordContext): Rule[] {
  const lower = password.toLowerCase();
  const local = (email ?? "").toLowerCase().split("@")[0];
  const nameParts = (fullName ?? "").toLowerCase().split(/\s+/).filter((p) => p.length >= 3);
  return [
    { key: "minLength", ok: password.length >= minLength },
    { key: "maxBytes", ok: new TextEncoder().encode(password).length <= 72 },
    { key: "uppercase", ok: /\p{Lu}/u.test(password) },
    { key: "lowercase", ok: /\p{Ll}/u.test(password) },
    { key: "digit", ok: /\p{Nd}/u.test(password) },
    { key: "special", ok: /[^\p{L}\p{Nd}]/u.test(password) },
    { key: "common", ok: password.length > 0 && !COMMON.some((c) => lower.includes(c)) },
    { key: "personal", ok: password.length > 0 && !(local.length >= 3 && lower.includes(local)) && !nameParts.some((p) => lower.includes(p)) },
    { key: "repeat", ok: password.length > 0 && !/(.)\1{3}/u.test(password) },
  ];
}

export function isPasswordAcceptable(password: string, context: PasswordContext) {
  return passwordRules(password, context).every((r) => r.ok);
}

const LEVELS = [
  { key: "tooWeak", bar: "bg-danger", text: "text-danger" },
  { key: "weak", bar: "bg-danger", text: "text-danger" },
  { key: "fair", bar: "bg-warning", text: "text-warning" },
  { key: "good", bar: "bg-brass-400", text: "text-brass-400" },
  { key: "strong", bar: "bg-jade-500", text: "text-jade-400" },
];

export function PasswordStrength({ password, ...context }: { password: string } & PasswordContext) {
  const t = useTranslations("auth.password");
  const rules = passwordRules(password, context);
  const met = rules.filter((r) => r.ok).length;
  const allMet = met === rules.length;
  const minLength = context.minLength ?? 12;
  // Policy compliance caps the score; extra length beyond the minimum earns "Strong".
  const level = !password ? 0 : allMet ? (password.length >= minLength + 4 ? 4 : 3) : Math.min(2, Math.floor((met / rules.length) * 3));
  const tone = LEVELS[level];
  const levelLabel = t(`levels.${tone.key}`);

  return (
    <div className="space-y-2">
      <div className="flex items-center gap-2">
        <div className="flex flex-1 gap-1" aria-hidden>
          {[1, 2, 3, 4].map((i) => (
            <span key={i} className={cn("h-1 flex-1 rounded-full transition-colors", password && i <= Math.max(level, 1) ? tone.bar : "bg-surface-2")} />
          ))}
        </div>
        {/* The level is spoken as text, not conveyed by the bar colour alone. */}
        <span role="status" aria-live="polite" className={cn("min-w-16 text-end text-[11px] font-medium", password ? tone.text : "text-muted")}>
          {password && (
            <>
              <span className="sr-only">{t("strengthLabel", { level: levelLabel })}</span>
              <span aria-hidden>{levelLabel}</span>
            </>
          )}
        </span>
      </div>
      <ul aria-label={t("requirements")} className="grid grid-cols-1 gap-x-3 gap-y-1 text-[11px] sm:grid-cols-2">
        {rules.map((r) => (
          <li key={r.key} className={cn("flex items-center gap-1.5", r.ok ? "text-jade-400" : "text-muted")}>
            {r.ok ? <Check className="h-3 w-3 shrink-0" aria-hidden /> : <X className="h-3 w-3 shrink-0 opacity-60" aria-hidden />}
            {t(`rules.${r.key}`, { min: minLength })}
            <span className="sr-only">: {r.ok ? t("met") : t("notMet")}</span>
          </li>
        ))}
      </ul>
    </div>
  );
}
