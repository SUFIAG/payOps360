import { Badge, type Tone } from "./primitives";
import { cn } from "@/lib/utils";
import { useEnumLabel } from "./enum-label";
import type { HealthStatus, PaymentStatus, Severity } from "@/types/api";

const paymentTone: Record<PaymentStatus, Tone> = {
  INITIATED: "gray", AUTHORIZED: "blue", CAPTURED: "blue", PROCESSING: "blue", SETTLED: "green",
  FAILED: "red", RETRY_PENDING: "amber", RETRY_IN_PROGRESS: "amber", RETRY_FAILED: "red",
  REFUNDED: "ink", CHARGEBACK: "red", CANCELLED: "gray",
};
export function PaymentStatusBadge({ status }: { status: PaymentStatus }) {
  const label = useEnumLabel();
  return <Badge tone={paymentTone[status]} dot>{label("paymentStatus", status)}</Badge>;
}

const severityTone: Record<Severity, Tone> = { LOW: "gray", MEDIUM: "amber", HIGH: "red", CRITICAL: "red" };
export function SeverityBadge({ severity }: { severity: Severity }) {
  const label = useEnumLabel();
  return (
    <Badge tone={severityTone[severity]} className={cn(severity === "CRITICAL" && "animate-pulse")}>{label("severity", severity)}</Badge>
  );
}

export function RiskBadge({ level, score }: { level: Severity; score?: number }) {
  const label = useEnumLabel();
  const tone: Tone = level === "LOW" ? "green" : level === "MEDIUM" ? "amber" : "red";
  return <Badge tone={tone}>{score !== undefined ? <span className="ltr-nums">{score} · </span> : ""}{label("risk", level)}</Badge>;
}

const healthColor: Record<HealthStatus, string> = {
  HEALTHY: "text-jade-400 bg-jade-400",
  DEGRADED: "text-warning bg-warning",
  CRITICAL: "text-danger bg-danger",
  UNKNOWN: "text-muted bg-muted",
};
/** Colour dot plus an accessible name, so status is never conveyed by colour alone. */
export function HealthDot({ status, className }: { status: HealthStatus; className?: string }) {
  const label = useEnumLabel();
  return (
    <span role="img" aria-label={label("health", status)} title={label("health", status)}
      className={cn("inline-block h-2.5 w-2.5 shrink-0 rounded-full", healthColor[status], status !== "UNKNOWN" && "animate-pulse-ring", className)} />
  );
}

export function GenericStatusBadge({ status }: { status: string }) {
  const tone: Tone = status === "RESOLVED" ? "green" : status === "OPEN" ? "red" : status === "ACKNOWLEDGED" ? "amber" : "blue";
  const label = useEnumLabel();
  return <Badge tone={tone} dot>{label("status", status)}</Badge>;
}
