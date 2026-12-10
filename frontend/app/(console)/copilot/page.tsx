"use client";

import { useTranslations } from "next-intl";
import {
  Activity, Brain, CreditCard, Eraser, EyeOff, FileClock, Lock, Route, ShieldAlert, ShieldCheck, Siren, Sparkles, TrendingUp,
} from "lucide-react";
import { CopilotChat, useConversation } from "@/components/ai/copilot-chat";
import { Button, Card, CardBody, CardHeader, Empty, PageHeader } from "@/components/ui/primitives";
import { usePermission } from "@/lib/auth/session";

const CAPABILITIES: { icon: React.ElementType; key: string }[] = [
  { icon: Activity, key: "kpis" },
  { icon: Brain, key: "rootCauses" },
  { icon: Route, key: "routing" },
  { icon: TrendingUp, key: "forecasting" },
  { icon: ShieldAlert, key: "risk" },
  { icon: Siren, key: "incidents" },
  { icon: CreditCard, key: "lookup" },
];

const GOVERNANCE: { icon: React.ElementType; key: string }[] = [
  { icon: Lock, key: "readOnly" },
  { icon: EyeOff, key: "masked" },
  { icon: FileClock, key: "audited" },
];

export default function CopilotPage() {
  const t = useTranslations("copilot");
  const allowed = usePermission("AI_USE");
  const { messages, reset } = useConversation();

  if (!allowed) {
    return (
      <Card>
        <Empty icon={<Lock className="h-8 w-8" aria-hidden />} title={t("restricted.title")} hint={t("restricted.hint")} />
      </Card>
    );
  }

  return (
    <>
      <PageHeader
        title={t("title")}
        subtitle={t("subtitle")}
      />
      <div className="grid gap-6 xl:grid-cols-[1fr_340px]">
        <Card className="flex h-[calc(100vh-10rem)] min-h-[480px] flex-col overflow-hidden">
          <CopilotChat />
        </Card>

        <div className="space-y-6">
          <Card>
            <CardHeader
              title={t("capabilities.title")}
              subtitle={t("capabilities.subtitle")}
              icon={<Sparkles className="h-4 w-4" />}
            />
            <CardBody>
              <ul className="space-y-3">
                {CAPABILITIES.map(({ icon: Icon, key }) => (
                  <li key={key} className="flex gap-3">
                    <span className="mt-0.5 flex h-7 w-7 shrink-0 items-center justify-center rounded-lg bg-surface-2 text-jade-400">
                      <Icon className="h-3.5 w-3.5" aria-hidden />
                    </span>
                    <div>
                      <p className="text-sm font-medium">{t(`capabilities.items.${key}.title`)}</p>
                      <p className="text-xs text-muted">{t(`capabilities.items.${key}.detail`)}</p>
                    </div>
                  </li>
                ))}
              </ul>
              <Button
                variant="secondary"
                className="mt-5 w-full"
                onClick={reset}
                disabled={messages.length === 0}
              >
                <Eraser className="h-4 w-4" aria-hidden /> {t("clear")}
              </Button>
            </CardBody>
          </Card>

          <Card>
            <CardHeader title={t("governance.title")} subtitle={t("governance.subtitle")} icon={<ShieldCheck className="h-4 w-4" />} />
            <CardBody>
              <ul className="space-y-2.5">
                {GOVERNANCE.map(({ icon: Icon, key }) => (
                  <li key={key} className="flex items-start gap-2.5 text-xs text-muted">
                    <Icon className="mt-0.5 h-3.5 w-3.5 shrink-0 text-jade-400" aria-hidden />
                    <span>{t(`governance.items.${key}`)}</span>
                  </li>
                ))}
              </ul>
              <p className="mt-4 rounded-lg border border-border bg-surface-2 px-3 py-2 text-[11px] text-muted">
                {t("governance.advisory")}
              </p>
            </CardBody>
          </Card>
        </div>
      </div>
    </>
  );
}
