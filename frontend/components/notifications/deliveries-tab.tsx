"use client";

import { useState } from "react";
import Link from "next/link";
import { useTranslations } from "next-intl";
import { useQuery } from "@tanstack/react-query";
import { ScrollText } from "lucide-react";
import { notificationsApi } from "@/lib/api/endpoints";
import { errorMessage } from "@/lib/api/client";
import { formatDateTime, formatNumber, humanize, timeAgo } from "@/lib/utils";
import {
  Badge, Card, CardBody, CardHeader, Empty, ErrorNote, Segmented, Skeleton, type Tone,
} from "@/components/ui/primitives";
import { SortHeader, useSort } from "@/components/ui/sort";
import { SeverityBadge } from "@/components/ui/status";
import type { DeliveryStatus, NotificationDelivery } from "@/types/api";
import { ChannelIcon, useChannelText, useEventText } from "./shared";

type Filter = DeliveryStatus | "ALL";
const statusTone: Record<DeliveryStatus, Tone> = { PENDING: "amber", SENT: "green", FAILED: "red" };
const MAX_ATTEMPTS = 5;
const SEVERITY_RANK: Record<string, number> = { LOW: 1, MEDIUM: 2, HIGH: 3, CRITICAL: 4 };

type SortKey = "when" | "channel" | "event" | "message" | "status" | "attempts";
const accessors: Record<SortKey, (d: NotificationDelivery) => string | number | null | undefined> = {
  when: (d) => d.createdAt,
  channel: (d) => d.channelName,
  event: (d) => d.eventType,
  message: (d) => (d.severity ? SEVERITY_RANK[d.severity] : 0),
  status: (d) => d.status,
  attempts: (d) => d.attempts,
};

export function DeliveriesTab() {
  const t = useTranslations("notifications.deliveries");
  const tn = useTranslations("notifications");
  const channelText = useChannelText();
  const eventText = useEventText();
  const [filter, setFilter] = useState<Filter>("ALL");
  const deliveries = useQuery({
    queryKey: ["notifications", "deliveries", filter],
    queryFn: () => notificationsApi.deliveries(filter === "ALL" ? undefined : filter, 200),
    refetchInterval: 10_000,
    placeholderData: (prev) => prev,
  });
  const sorted = useSort<NotificationDelivery, SortKey>(deliveries.data, accessors, { key: "when", dir: "desc" });
  const label = (group: "sources" | "deliveryStatus", value: string) =>
    tn.has(`${group}.${value}`) ? tn(`${group}.${value}`) : humanize(value);
  const sortProps = { sort: sorted.sort, onSort: sorted.toggle };

  return (
    <Card>
      <CardHeader
        icon={<ScrollText className="h-4 w-4" aria-hidden />}
        title={t("title")}
        subtitle={t("subtitle")}
        actions={
          <Segmented value={filter} onChange={setFilter} options={[
            { value: "ALL", label: t("all") },
            { value: "PENDING", label: label("deliveryStatus", "PENDING") },
            { value: "SENT", label: label("deliveryStatus", "SENT") },
            { value: "FAILED", label: label("deliveryStatus", "FAILED") },
          ]} />
        }
      />
      <CardBody className="p-0">
        <div className="px-5"><ErrorNote message={deliveries.error ? errorMessage(deliveries.error) : null} /></div>
        {deliveries.isLoading ? (
          <div className="space-y-3 p-5">{Array.from({ length: 5 }).map((_, i) => <Skeleton key={i} className="h-12 w-full" />)}</div>
        ) : !deliveries.data?.length ? (
          <Empty icon={<ScrollText className="h-8 w-8" aria-hidden />} title={t("emptyTitle")} hint={t("emptyHint")} />
        ) : (
          <div className="overflow-x-auto">
            <table className="w-full text-sm">
              <caption className="sr-only">{t("caption")}</caption>
              <thead>
                <tr className="border-b border-border text-start text-[11px] uppercase tracking-wider text-muted">
                  <SortHeader className="px-5 py-2.5 text-start font-medium" label={t("columns.when")} column="when" {...sortProps} />
                  <SortHeader className="px-3 py-2.5 text-start font-medium" label={t("columns.channel")} column="channel" {...sortProps} />
                  <SortHeader className="px-3 py-2.5 text-start font-medium" label={t("columns.event")} column="event" {...sortProps} />
                  <SortHeader className="px-3 py-2.5 text-start font-medium" label={t("columns.message")} column="message" {...sortProps} />
                  <SortHeader className="px-3 py-2.5 text-start font-medium" label={t("columns.status")} column="status" {...sortProps} />
                  <SortHeader className="px-5 py-2.5 text-start font-medium" label={t("columns.attempts")} column="attempts" {...sortProps} />
                </tr>
              </thead>
              <tbody className="divide-y divide-border">
                {sorted.rows.map((d) => (
                  <tr key={d.id} className="align-top">
                    <td className="whitespace-nowrap px-5 py-3 text-xs text-muted" title={formatDateTime(d.createdAt)}>{timeAgo(d.createdAt)}</td>
                    <td className="px-3 py-3">
                      <div className="flex items-center gap-2">
                        <ChannelIcon type={d.channelType} className="h-7 w-7 rounded-lg" />
                        <div>
                          <p className="font-medium">{d.channelName}</p>
                          <p className="text-[11px] text-muted">{channelText(d.channelType, "label")}</p>
                        </div>
                      </div>
                    </td>
                    <td className="px-3 py-3">
                      <div className="flex flex-col items-start gap-1">
                        <Badge tone={d.source === "ESCALATION" ? "amber" : d.source === "TEST" ? "blue" : "ink"}>{label("sources", d.source)}</Badge>
                        <span className="text-xs text-muted">{eventText(d.eventType)}</span>
                      </div>
                    </td>
                    <td className="max-w-md px-3 py-3">
                      <div className="flex items-center gap-2">
                        {d.severity && <SeverityBadge severity={d.severity} />}
                        {d.subjectType === "INCIDENT" && d.subjectReference ? (
                          <Link href={`/incidents/${encodeURIComponent(d.subjectReference)}`} className="font-mono text-[11px] text-jade-400 hover:underline" dir="ltr">{d.subjectReference}</Link>
                        ) : d.subjectReference && <span className="font-mono text-[11px] text-muted" dir="ltr">{d.subjectReference}</span>}
                      </div>
                      <p className="mt-1 truncate">{d.title}</p>
                      {d.lastError && <p className="mt-1 break-words text-xs text-danger" dir="auto">{d.lastError}</p>}
                    </td>
                    <td className="px-3 py-3">
                      <Badge tone={statusTone[d.status]} dot>{label("deliveryStatus", d.status)}</Badge>
                      {d.status === "PENDING" && d.nextAttemptAt && <p className="mt-1 text-[11px] text-muted">{t("nextAttempt", { time: timeAgo(d.nextAttemptAt) })}</p>}
                      {d.sentAt && <p className="mt-1 text-[11px] text-muted" title={formatDateTime(d.sentAt)}>{timeAgo(d.sentAt)}</p>}
                    </td>
                    <td className="px-5 py-3 font-mono text-xs">
                      <span dir="ltr">{t("attempts", { attempts: formatNumber(d.attempts), max: formatNumber(MAX_ATTEMPTS) })}</span>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </CardBody>
    </Card>
  );
}
