"use client";

import { useTranslations } from "next-intl";
import { useQuery } from "@tanstack/react-query";
import { routingApi, type RoutingSimulation } from "@/lib/api/phase5";
import { Badge, Card, CardBody, CardHeader } from "@/components/ui/primitives";
import { useEnumLabel } from "@/components/phase5/ui";

export function RoutingResult({ result }: { result: RoutingSimulation }) {
  const t = useTranslations("routing");
  const label = useEnumLabel("routing");
  return (
    <div className="space-y-2 text-sm">
      <p><span className="text-muted">{t("chosen")}:</span> <strong dir="ltr">{result.chosenProvider ?? "—"}</strong> · {result.ruleName ?? "—"} · {label(result.strategy)}</p>
      <ul className="list-disc ps-5 text-muted">{result.reasons.map((r, i) => <li key={i}>{r}</li>)}</ul>
      <ul className="space-y-1">
        {result.candidates.map((c) => (
          <li key={c.providerCode} className="flex gap-2"><span className="w-6 tabular-nums">{c.rank}</span><span dir="ltr" className="font-mono text-xs">{c.providerCode}</span><Badge tone={c.eligible ? "green" : "gray"}>{label(c.verdict)}</Badge><span className="text-xs text-muted">{c.detail}</span></li>
        ))}
      </ul>
    </div>
  );
}

/** Smart-routing decision for one payment; hidden when the payment was not routed automatically. */
export function RoutingCard({ reference }: { reference: string }) {
  const t = useTranslations("routing");
  const decision = useQuery({ queryKey: ["routing", "decision", reference], queryFn: () => routingApi.decision(reference), retry: false });
  if (!decision.data) return null;
  return (
    <Card>
      <CardHeader title={t("decisionTitle")} subtitle={decision.data.failedOver ? t("failedOver") : undefined} />
      <CardBody><RoutingResult result={decision.data} /></CardBody>
    </Card>
  );
}
