"use client";

import { useState } from "react";
import { useTranslations } from "next-intl";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { Pencil, Plus, Route, Server, Trash2 } from "lucide-react";
import { notificationsApi, providersApi } from "@/lib/api/endpoints";
import { errorMessage } from "@/lib/api/client";
import { notify } from "@/lib/toast";
import {
  Badge, Button, Card, CardBody, CardHeader, Empty, ErrorNote, Input, Label, Select, Skeleton,
} from "@/components/ui/primitives";
import { Dialog, DialogContent } from "@/components/ui/dialog";
import { confirmAction } from "@/components/ui/confirm";
import { useEnumLabel } from "@/components/ui/enum-label";
import { SeverityBadge } from "@/components/ui/status";
import type { NotificationChannel, NotificationEventType, NotificationRule, Severity } from "@/types/api";
import { ChannelPicker, EVENT_TYPES, SEVERITIES, Toggle, channelNames, useEventText } from "./shared";

export function RulesTab() {
  const t = useTranslations("notifications.rules");
  const eventText = useEventText();
  const queryClient = useQueryClient();
  const rules = useQuery({ queryKey: ["notifications", "rules"], queryFn: notificationsApi.rules });
  const channels = useQuery({ queryKey: ["notifications", "channels"], queryFn: notificationsApi.channels });
  const [editing, setEditing] = useState<NotificationRule | null>(null);
  const [creating, setCreating] = useState(false);

  const remove = useMutation({
    mutationFn: (id: string) => notificationsApi.deleteRule(id),
    onSuccess: () => {
      notify.success(t("deleted"));
      return queryClient.invalidateQueries({ queryKey: ["notifications", "rules"] });
    },
    onError: (e) => notify.error(e),
  });
  const allChannels = channels.data ?? [];

  const askDelete = async (r: NotificationRule) => {
    const ok = await confirmAction({
      title: t("confirmDelete.title", { name: r.name }),
      description: t("confirmDelete.description"),
      confirmLabel: t("confirmDelete.confirm"),
      tone: "danger",
    });
    if (ok) remove.mutate(r.id);
  };

  const th = "px-3 py-2.5 font-medium";

  return (
    <Card>
      <CardHeader
        icon={<Route className="h-4 w-4" aria-hidden />}
        title={t("title")}
        subtitle={t("subtitle")}
        actions={<Button size="sm" onClick={() => setCreating(true)} disabled={!allChannels.length}><Plus className="h-4 w-4" aria-hidden /> {t("add")}</Button>}
      />
      <CardBody className="p-0">
        <div className="px-5"><ErrorNote message={rules.error ? errorMessage(rules.error) : null} /></div>
        {rules.isLoading ? (
          <div className="space-y-3 p-5">{Array.from({ length: 3 }).map((_, i) => <Skeleton key={i} className="h-12 w-full" />)}</div>
        ) : !rules.data?.length ? (
          <Empty icon={<Route className="h-8 w-8" aria-hidden />} title={t("emptyTitle")}
            hint={allChannels.length ? t("emptyHint") : t("emptyHintNoChannels")} />
        ) : (
          <div className="overflow-x-auto">
            <table className="w-full text-sm">
              <caption className="sr-only">{t("caption")}</caption>
              <thead>
                <tr className="border-b border-border text-start text-[11px] uppercase tracking-wider text-muted">
                  <th scope="col" className="px-5 py-2.5 text-start font-medium">{t("columns.rule")}</th>
                  <th scope="col" className={`${th} text-start`}>{t("columns.event")}</th>
                  <th scope="col" className={`${th} text-start`}>{t("columns.minSeverity")}</th>
                  <th scope="col" className={`${th} text-start`}>{t("columns.provider")}</th>
                  <th scope="col" className={`${th} text-start`}>{t("columns.channels")}</th>
                  <th scope="col" className="px-5 py-2.5"><span className="sr-only">{t("columns.actions")}</span></th>
                </tr>
              </thead>
              <tbody className="divide-y divide-border">
                {rules.data.map((r) => (
                  <tr key={r.id} className={r.enabled ? "" : "opacity-60"}>
                    <td className="px-5 py-3">
                      <div className="flex items-center gap-2">
                        <span className="font-medium">{r.name}</span>
                        {!r.enabled && <Badge tone="gray">{t("disabled")}</Badge>}
                      </div>
                    </td>
                    <td className="px-3 py-3">{eventText(r.eventType)}</td>
                    <td className="px-3 py-3"><SeverityBadge severity={r.minSeverity} /></td>
                    <td className="px-3 py-3 text-muted">
                      {r.providerCode
                        ? <span className="inline-flex items-center gap-1" dir="ltr"><Server className="h-3 w-3" aria-hidden />{r.providerCode}</span>
                        : t("any")}
                    </td>
                    <td className="max-w-64 truncate px-3 py-3 text-muted">{channelNames(r.channelIds, allChannels)}</td>
                    <td className="whitespace-nowrap px-5 py-3 text-end">
                      <Button size="sm" variant="ghost" onClick={() => setEditing(r)} aria-label={t("editLabel", { name: r.name })}><Pencil className="h-3.5 w-3.5" aria-hidden /></Button>
                      <Button size="sm" variant="ghost" aria-label={t("deleteLabel", { name: r.name })}
                        loading={remove.isPending && remove.variables === r.id}
                        onClick={() => askDelete(r)}>
                        <Trash2 className="h-3.5 w-3.5" aria-hidden />
                      </Button>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </CardBody>

      <RuleDialog channels={allChannels} open={creating} onOpenChange={setCreating} />
      <RuleDialog key={editing?.id ?? "none"} channels={allChannels} rule={editing ?? undefined} open={!!editing}
        onOpenChange={(o) => !o && setEditing(null)} />
    </Card>
  );
}

function RuleDialog({ rule, channels, open, onOpenChange }: {
  rule?: NotificationRule; channels: NotificationChannel[]; open: boolean; onOpenChange: (open: boolean) => void;
}) {
  const t = useTranslations("notifications.rules.dialog");
  const ts = useTranslations("notifications.shared");
  const tc = useTranslations("common.actions");
  const eventText = useEventText();
  const enumLabel = useEnumLabel();
  const queryClient = useQueryClient();
  const [name, setName] = useState(rule?.name ?? "");
  const [eventType, setEventType] = useState<NotificationEventType>(rule?.eventType ?? "INCIDENT_OPENED");
  const [minSeverity, setMinSeverity] = useState<Severity>(rule?.minSeverity ?? "HIGH");
  const [providerCode, setProviderCode] = useState(rule?.providerCode ?? "");
  const [channelIds, setChannelIds] = useState<string[]>(rule?.channelIds ?? []);
  const [enabled, setEnabled] = useState(rule?.enabled ?? true);
  const providers = useQuery({ queryKey: ["providers"], queryFn: providersApi.list, enabled: open, staleTime: 60_000 });

  const save = useMutation({
    mutationFn: () => {
      const input = { name: name.trim(), eventType, minSeverity, providerCode: providerCode || undefined, channelIds, enabled };
      return rule ? notificationsApi.updateRule(rule.id, input) : notificationsApi.createRule(input);
    },
    onSuccess: async () => {
      notify.success(rule ? t("saved") : t("created"));
      await queryClient.invalidateQueries({ queryKey: ["notifications", "rules"] });
      setOpen(false);
    },
    onError: (e) => notify.error(e),
  });

  function setOpen(next: boolean) {
    if (!next && !rule) {
      setName(""); setEventType("INCIDENT_OPENED"); setMinSeverity("HIGH"); setProviderCode(""); setChannelIds([]); setEnabled(true);
      save.reset();
    }
    onOpenChange(next);
  }

  const canSave = !!name.trim() && channelIds.length > 0;

  return (
    <Dialog open={open} onOpenChange={setOpen}>
      <DialogContent title={rule ? t("titleEdit") : t("titleNew")} description={t("description")} className="max-w-xl">
        <form className="space-y-4" onSubmit={(e) => { e.preventDefault(); if (canSave) save.mutate(); }}>
          <div>
            <Label htmlFor="rule-name">{t("name")}</Label>
            <Input id="rule-name" required autoFocus maxLength={120} value={name} onChange={(e) => setName(e.target.value)} placeholder={t("namePlaceholder")} />
          </div>
          <div className="grid gap-4 sm:grid-cols-2">
            <div>
              <Label htmlFor="rule-event">{t("event")}</Label>
              <Select id="rule-event" className="w-full" value={eventType} onChange={(e) => setEventType(e.target.value as NotificationEventType)}
                aria-describedby="rule-event-hint">
                {EVENT_TYPES.map((et) => <option key={et} value={et}>{eventText(et)}</option>)}
              </Select>
              <p id="rule-event-hint" className="mt-1 text-xs text-muted">{eventText(eventType, "hint")}</p>
            </div>
            <div>
              <Label htmlFor="rule-severity">{t("minSeverity")}</Label>
              <Select id="rule-severity" className="w-full" value={minSeverity} onChange={(e) => setMinSeverity(e.target.value as Severity)}>
                {SEVERITIES.map((s) => <option key={s} value={s}>{ts("severityAndAbove", { severity: enumLabel("severity", s) })}</option>)}
              </Select>
            </div>
          </div>
          <div>
            <Label htmlFor="rule-provider">{t("provider")}</Label>
            <Select id="rule-provider" className="w-full" value={providerCode} onChange={(e) => setProviderCode(e.target.value)}>
              <option value="">{t("anyProvider")}</option>
              {providers.data?.map((p) => <option key={p.code} value={p.code}>{p.name} ({p.code})</option>)}
              {providerCode && !providers.data?.some((p) => p.code === providerCode) && <option value={providerCode}>{providerCode}</option>}
            </Select>
          </div>
          <div>
            <p className="mb-1.5 block text-xs font-medium uppercase tracking-wider text-muted" id="rule-channels-label">{t("channels")} *</p>
            <ChannelPicker idPrefix="rule-channel" channels={channels} value={channelIds} onChange={setChannelIds} label={t("channels")} />
          </div>
          <Toggle id="rule-enabled" checked={enabled} onChange={setEnabled} label={t("enabled")} />
          <div className="flex justify-end gap-2">
            <Button type="button" variant="ghost" onClick={() => setOpen(false)}>{tc("cancel")}</Button>
            <Button type="submit" loading={save.isPending} disabled={!canSave}>{rule ? t("save") : t("create")}</Button>
          </div>
        </form>
      </DialogContent>
    </Dialog>
  );
}
