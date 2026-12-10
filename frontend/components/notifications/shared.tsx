"use client";

import { useTranslations } from "next-intl";
import { Mail, MessageSquare, PhoneCall, Users, Webhook } from "lucide-react";
import { cn, humanize } from "@/lib/utils";
import type { ChannelType, NotificationChannel, NotificationEventType, Severity } from "@/types/api";

export const SEVERITIES: Severity[] = ["LOW", "MEDIUM", "HIGH", "CRITICAL"];

/** Visual metadata per channel type; texts live in notifications.channelTypes.<TYPE>.* */
export const CHANNEL_META: Record<ChannelType, { icon: React.ElementType; className: string }> = {
  EMAIL: { icon: Mail, className: "bg-info/12 text-info" },
  SLACK: { icon: MessageSquare, className: "bg-brass-400/12 text-brass-400" },
  MS_TEAMS: { icon: Users, className: "bg-ink-400/15 text-muted" },
  WEBHOOK: { icon: Webhook, className: "bg-jade-500/12 text-jade-400" },
  PAGERDUTY: { icon: PhoneCall, className: "bg-danger/12 text-danger" },
};

export const CHANNEL_TYPES = Object.keys(CHANNEL_META) as ChannelType[];

/** Signature header format of signed webhooks (code, not translated). */
export const WEBHOOK_SIGNATURE_FORMAT = 'X-PayOps-Signature: t=<unix>,v1=hex(hmac(secret, "<t>.<body>"))';

export const EVENT_TYPES: NotificationEventType[] = [
  "ALERT_RAISED", "INCIDENT_OPENED", "INCIDENT_ESCALATED", "INCIDENT_SLA_BREACHED", "INCIDENT_RESOLVED", "PROVIDER_DEGRADED",
  "RECONCILIATION_EXCEPTIONS",
];

/** Translated channel-type texts: label, targetLabel, placeholder, hint. */
export function useChannelText() {
  const t = useTranslations("notifications.channelTypes");
  return (type: ChannelType, field: "label" | "targetLabel" | "placeholder" | "hint") => {
    const key = `${type}.${field}`;
    return t.has(key) ? t(key) : field === "label" ? humanize(type) : "";
  };
}

/** Translated event-type texts (label or hint), with humanised fallback for unknown events. */
export function useEventText() {
  const t = useTranslations("notifications.events");
  return (type: string, field: "label" | "hint" = "label") => {
    const key = `${type}.${field}`;
    return t.has(key) ? t(key) : field === "label" ? humanize(type) : "";
  };
}

export function ChannelIcon({ type, className }: { type: ChannelType; className?: string }) {
  const meta = CHANNEL_META[type];
  const Icon = meta.icon;
  return (
    <span className={cn("flex h-9 w-9 shrink-0 items-center justify-center rounded-xl", meta.className, className)} aria-hidden>
      <Icon className="h-4 w-4" />
    </span>
  );
}

/** Checkbox list for picking channels. */
export function ChannelPicker({ channels, value, onChange, idPrefix, label }: {
  channels: NotificationChannel[]; value: string[]; onChange: (ids: string[]) => void; idPrefix: string; label?: string;
}) {
  const t = useTranslations("notifications.shared");
  if (channels.length === 0) {
    return <p className="text-sm text-muted">{t("pickerEmpty")}</p>;
  }
  return (
    <div role="group" aria-label={label} className="grid max-h-52 gap-1.5 overflow-y-auto pe-1 sm:grid-cols-2">
      {channels.map((c) => {
        const checked = value.includes(c.id);
        const Icon = CHANNEL_META[c.type].icon;
        return (
          <label
            key={c.id}
            htmlFor={`${idPrefix}-${c.id}`}
            className={cn(
              "flex cursor-pointer items-center gap-2 rounded-lg border px-2.5 py-2 text-sm transition-colors",
              checked ? "border-jade-500/50 bg-jade-500/10" : "border-border hover:border-jade-500/30",
              !c.enabled && "opacity-60",
            )}
          >
            <input
              id={`${idPrefix}-${c.id}`}
              type="checkbox"
              className="h-4 w-4 accent-[#0e7c5b]"
              checked={checked}
              onChange={(e) => onChange(e.target.checked ? [...value, c.id] : value.filter((id) => id !== c.id))}
            />
            <Icon className="h-3.5 w-3.5 text-muted" aria-hidden />
            <span className="truncate">{c.name}</span>
            {!c.enabled && <span className="ms-auto text-[10px] uppercase text-muted">{t("off")}</span>}
          </label>
        );
      })}
    </div>
  );
}

export function Toggle({ checked, onChange, label, id }: { checked: boolean; onChange: (v: boolean) => void; label: string; id: string }) {
  return (
    <label htmlFor={id} className="inline-flex cursor-pointer items-center gap-2 text-sm">
      <button
        id={id}
        type="button"
        role="switch"
        aria-checked={checked}
        onClick={() => onChange(!checked)}
        className={cn(
          "relative h-5 w-9 rounded-full transition-colors cursor-pointer focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-jade-400/60",
          checked ? "bg-jade-600" : "bg-surface-2 border border-border",
        )}
      >
        <span className={cn("absolute top-0.5 h-4 w-4 rounded-full bg-white shadow transition-all", checked ? "start-[18px]" : "start-0.5")} />
      </button>
      {label}
    </label>
  );
}

export function channelNames(ids: string[], channels: NotificationChannel[]) {
  const names = ids.map((id) => channels.find((c) => c.id === id)?.name).filter(Boolean) as string[];
  return names.length ? names.join(", ") : "—";
}
