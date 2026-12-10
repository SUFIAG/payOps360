"use client";

import { useEffect, useState } from "react";
import { useTranslations } from "next-intl";
import { AlarmClock, BellRing, CircleCheck, TimerOff } from "lucide-react";
import { Badge, type Tone } from "@/components/ui/primitives";
import { cn, formatDateTime, formatNumber } from "@/lib/utils";
import type { Incident } from "@/types/api";

/** Re-renders every `intervalMs` so countdowns tick between refetches. */
export function useNow(intervalMs = 1000) {
  const [now, setNow] = useState(() => Date.now());
  useEffect(() => {
    const id = setInterval(() => setNow(Date.now()), intervalMs);
    return () => clearInterval(id);
  }, [intervalMs]);
  return now;
}

/** Compact, translated duration ("2h 05m" / "2 س 5 د") with Latin digits like the rest of the console. */
export function useFormatDuration() {
  const t = useTranslations("incidents.sla.duration");
  return (totalSeconds: number) => {
    const s = Math.abs(Math.round(totalSeconds));
    const d = Math.floor(s / 86_400);
    const h = Math.floor((s % 86_400) / 3600);
    const m = Math.floor((s % 3600) / 60);
    const sec = s % 60;
    if (d > 0) return t("dh", { d: formatNumber(d), h: formatNumber(h) });
    if (h > 0) return t("hm", { h: formatNumber(h), m: formatNumber(m) });
    if (m > 0) return t("ms", { m: formatNumber(m), s: sec.toString().padStart(2, "0") });
    return t("s", { s: formatNumber(sec) });
  };
}

type SlaKind = "ack" | "resolve";
/** met / breached: the timer has stopped. overdue / atRisk / onTrack: still counting. */
type SlaPhase = "met" | "breached" | "overdue" | "atRisk" | "onTrack";

interface SlaState { tone: Tone; phase: SlaPhase; seconds: number; breached: boolean; pending: boolean }

/** Derives the live state of one SLA timer of an incident. */
export function slaState(incident: Incident, kind: SlaKind, now: number): SlaState | null {
  const sla = incident.sla;
  if (!sla) return null;
  const due = kind === "ack" ? sla.ackDueAt : sla.resolveDueAt;
  if (!due) return null;
  const pending = kind === "ack"
    ? sla.ackRemainingSeconds !== undefined && sla.ackRemainingSeconds !== null
    : sla.resolveRemainingSeconds !== undefined && sla.resolveRemainingSeconds !== null;
  const flagged = kind === "ack" ? sla.ackBreached : sla.resolveBreached;
  if (!pending) {
    return flagged
      ? { tone: "red", phase: "breached", seconds: 0, breached: true, pending: false }
      : { tone: "green", phase: "met", seconds: 0, breached: false, pending: false };
  }
  const remaining = (new Date(due).getTime() - now) / 1000;
  if (remaining <= 0 || flagged) {
    return { tone: "red", phase: "overdue", seconds: Math.min(remaining, 0), breached: true, pending: true };
  }
  return remaining < 300
    ? { tone: "amber", phase: "atRisk", seconds: remaining, breached: false, pending: true }
    : { tone: "blue", phase: "onTrack", seconds: remaining, breached: false, pending: true };
}

/** Text of an SLA state. Never colour-only: breached / at-risk timers carry a word as well. */
function useSlaText() {
  const t = useTranslations("incidents.sla");
  const duration = useFormatDuration();
  return (state: SlaState) => {
    switch (state.phase) {
      case "met": return { status: t("met"), detail: null };
      case "breached": return { status: t("breachedLower"), detail: null };
      case "overdue": return { status: t("breached"), detail: t("overdue", { duration: duration(state.seconds) }) };
      case "atRisk": return { status: t("atRisk"), detail: t("left", { duration: duration(state.seconds) }) };
      default: return { status: null, detail: t("left", { duration: duration(state.seconds) }) };
    }
  };
}

function SlaIcon({ state }: { state: SlaState }) {
  const Icon = state.breached ? TimerOff : state.pending ? AlarmClock : CircleCheck;
  return <Icon className="h-3 w-3" aria-hidden />;
}

/** Countdown chip for the acknowledge or resolve SLA of an incident. */
export function SlaChip({ incident, kind, className }: { incident: Incident; kind: SlaKind; className?: string }) {
  const t = useTranslations("incidents.sla");
  const text = useSlaText();
  const now = useNow();
  const state = slaState(incident, kind, now);
  if (!state) return null;
  const label = t(kind);
  const due = kind === "ack" ? incident.sla?.ackDueAt : incident.sla?.resolveDueAt;
  const { status, detail } = text(state);
  return (
    <Badge
      tone={state.tone}
      className={cn("tabular-nums", state.breached && state.pending && "animate-pulse motion-reduce:animate-none", className)}
    >
      <span
        title={due ? t("due", { kind: t(kind === "ack" ? "ackFull" : "resolveFull"), date: formatDateTime(due) }) : undefined}
        className="inline-flex items-center gap-1"
      >
        <SlaIcon state={state} />
        <span>{label}</span>
        {status && <span className="font-semibold">{status}</span>}
        {detail && <span className="font-mono ltr-nums">{detail}</span>}
      </span>
    </Badge>
  );
}

/** Compact SLA badge for lists: the most urgent pending timer, or the overall outcome. */
export function SlaBadge({ incident }: { incident: Incident }) {
  const t = useTranslations("incidents.sla");
  const text = useSlaText();
  const now = useNow(5000);
  const ack = slaState(incident, "ack", now);
  const resolve = slaState(incident, "resolve", now);
  if (!ack && !resolve) return null;
  const pending = [ack, resolve].find((s) => s?.pending);
  if (pending) {
    const kind = ack?.pending ? t("ack") : t("resolve");
    const { status, detail } = text(pending);
    return (
      <Badge tone={pending.tone} className="tabular-nums">
        <SlaIcon state={pending} />
        <span>{kind}</span>
        {status && <span className="font-semibold">{status}</span>}
        {detail && <span className="font-mono ltr-nums">{detail}</span>}
      </Badge>
    );
  }
  const breached = !!(ack?.breached || resolve?.breached);
  return (
    <Badge tone={breached ? "red" : "green"}>
      {breached ? <TimerOff className="h-3 w-3" aria-hidden /> : <CircleCheck className="h-3 w-3" aria-hidden />}
      {breached ? t("slaBreached") : t("slaMet")}
    </Badge>
  );
}

export function EscalationBadge({ level }: { level: number }) {
  const t = useTranslations("incidents.sla");
  if (!level) return null;
  const title = t("escalationTitle", { level: formatNumber(level) });
  return (
    <span title={title}>
      <Badge tone={level >= 2 ? "red" : "amber"}>
        <BellRing className="h-3 w-3" aria-hidden /> {t("escalation", { level: formatNumber(level) })}
        <span className="sr-only">{title}</span>
      </Badge>
    </span>
  );
}
