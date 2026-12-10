"use client";

import { useState } from "react";
import { useTranslations } from "next-intl";
import { Lock } from "lucide-react";
import { usePermission } from "@/lib/auth/session";
import { Card, Empty, PageHeader, Segmented } from "@/components/ui/primitives";
import { ChannelsTab } from "@/components/notifications/channels-tab";
import { RulesTab } from "@/components/notifications/rules-tab";
import { EscalationTab } from "@/components/notifications/escalation-tab";
import { DeliveriesTab } from "@/components/notifications/deliveries-tab";

type Tab = "channels" | "rules" | "escalation" | "deliveries";

const TABS: Tab[] = ["channels", "rules", "escalation", "deliveries"];

export default function NotificationsSettingsPage() {
  const t = useTranslations("notifications.page");
  const canManage = usePermission("NOTIFICATION_MANAGE");
  const [tab, setTab] = useState<Tab>("channels");

  if (!canManage) {
    return (
      <div>
        <PageHeader title={t("title")} />
        <Card>
          <Empty icon={<Lock className="h-8 w-8" aria-hidden />} title={t("access.title")} hint={t("access.hint")} />
        </Card>
      </div>
    );
  }

  return (
    <div>
      <PageHeader
        title={t("title")}
        subtitle={t("subtitle")}
        actions={<Segmented value={tab} options={TABS.map((value) => ({ value, label: t(`tabs.${value}`) }))} onChange={setTab} />}
      />
      {tab === "channels" && <ChannelsTab />}
      {tab === "rules" && <RulesTab />}
      {tab === "escalation" && <EscalationTab />}
      {tab === "deliveries" && <DeliveriesTab />}
    </div>
  );
}
