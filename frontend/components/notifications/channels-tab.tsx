"use client";

import { useState } from "react";
import { useTranslations } from "next-intl";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { CheckCircle2, KeyRound, Pencil, Plus, Radio, Send, Trash2, XCircle } from "lucide-react";
import { notificationsApi } from "@/lib/api/endpoints";
import { errorMessage } from "@/lib/api/client";
import { notify } from "@/lib/toast";
import { cn, timeAgo } from "@/lib/utils";
import {
  Badge, Button, Card, CardBody, CardHeader, Empty, ErrorNote, Input, Label, Skeleton,
} from "@/components/ui/primitives";
import { Dialog, DialogContent } from "@/components/ui/dialog";
import { confirmAction } from "@/components/ui/confirm";
import type { ChannelInput, ChannelTestResult, ChannelType, NotificationChannel } from "@/types/api";
import { CHANNEL_TYPES, ChannelIcon, Toggle, WEBHOOK_SIGNATURE_FORMAT, useChannelText } from "./shared";

/** Toast for a channel test: success or the delivery error returned by the provider. */
function useTestToast() {
  const t = useTranslations("notifications.channels");
  return (result: ChannelTestResult) =>
    result.success
      ? notify.success(t("testSent", { detail: result.detail }))
      : notify.error(new Error(t("testFailed", { detail: result.detail })));
}

export function ChannelsTab() {
  const t = useTranslations("notifications.channels");
  const text = useChannelText();
  const testToast = useTestToast();
  const queryClient = useQueryClient();
  const channels = useQuery({ queryKey: ["notifications", "channels"], queryFn: notificationsApi.channels });
  const [editing, setEditing] = useState<NotificationChannel | null>(null);
  const [creating, setCreating] = useState(false);
  const [results, setResults] = useState<Record<string, ChannelTestResult>>({});

  const test = useMutation({
    mutationFn: (id: string) => notificationsApi.testChannel(id),
    onSuccess: (result, id) => {
      setResults((r) => ({ ...r, [id]: result }));
      testToast(result);
      queryClient.invalidateQueries({ queryKey: ["notifications", "deliveries"] });
    },
    onError: (e) => notify.error(e),
  });
  const remove = useMutation({
    mutationFn: (id: string) => notificationsApi.deleteChannel(id),
    onSuccess: () => {
      notify.success(t("deleted"));
      return queryClient.invalidateQueries({ queryKey: ["notifications"] });
    },
    onError: (e) => notify.error(e),
  });

  const askDelete = async (c: NotificationChannel) => {
    const ok = await confirmAction({
      title: t("confirmDelete.title", { name: c.name }),
      description: t("confirmDelete.description"),
      confirmLabel: t("confirmDelete.confirm"),
      tone: "danger",
    });
    if (ok) remove.mutate(c.id);
  };

  return (
    <Card>
      <CardHeader
        icon={<Radio className="h-4 w-4" aria-hidden />}
        title={t("title")}
        subtitle={t("subtitle")}
        actions={<Button size="sm" onClick={() => setCreating(true)}><Plus className="h-4 w-4" aria-hidden /> {t("add")}</Button>}
      />
      <CardBody>
        <ErrorNote message={channels.error ? errorMessage(channels.error) : null} />
        {channels.isLoading ? (
          <div className="space-y-3">{Array.from({ length: 3 }).map((_, i) => <Skeleton key={i} className="h-16 w-full" />)}</div>
        ) : !channels.data?.length ? (
          <Empty icon={<Radio className="h-8 w-8" aria-hidden />} title={t("emptyTitle")} hint={t("emptyHint")} />
        ) : (
          <ul className="divide-y divide-border">
            {channels.data.map((c) => {
              const result = results[c.id];
              return (
                <li key={c.id} className="flex flex-col gap-3 py-4 md:flex-row md:items-center">
                  <div className="flex min-w-0 flex-1 items-center gap-3">
                    <ChannelIcon type={c.type} />
                    <div className="min-w-0">
                      <div className="flex flex-wrap items-center gap-2">
                        <span className="font-medium">{c.name}</span>
                        <Badge tone="ink">{text(c.type, "label")}</Badge>
                        <Badge tone={c.enabled ? "green" : "gray"} dot>{c.enabled ? t("active") : t("disabled")}</Badge>
                        {c.hasSigningSecret && <Badge tone="brass"><KeyRound className="h-3 w-3" aria-hidden /> {t("signed")}</Badge>}
                      </div>
                      <p className="mt-0.5 truncate font-mono text-xs text-muted" dir="ltr">{c.target}</p>
                      {result && (
                        <p className={cn("mt-1 flex items-center gap-1 text-xs", result.success ? "text-jade-400" : "text-danger")} aria-live="polite">
                          {result.success ? <CheckCircle2 className="h-3.5 w-3.5" aria-hidden /> : <XCircle className="h-3.5 w-3.5" aria-hidden />}
                          {result.success ? t("testSent", { detail: result.detail }) : t("testFailed", { detail: result.detail })} · {timeAgo(result.delivery.createdAt)}
                        </p>
                      )}
                    </div>
                  </div>
                  <div className="flex items-center gap-2">
                    <Button size="sm" variant="secondary" loading={test.isPending && test.variables === c.id}
                      disabled={!c.enabled || test.isPending} onClick={() => test.mutate(c.id)} aria-label={t("testLabel", { name: c.name })}>
                      <Send className="h-3.5 w-3.5" aria-hidden /> {t("test")}
                    </Button>
                    <Button size="sm" variant="ghost" onClick={() => setEditing(c)} aria-label={t("editLabel", { name: c.name })}>
                      <Pencil className="h-3.5 w-3.5" aria-hidden /> {t("edit")}
                    </Button>
                    <Button size="sm" variant="ghost" aria-label={t("deleteLabel", { name: c.name })}
                      loading={remove.isPending && remove.variables === c.id}
                      onClick={() => askDelete(c)}>
                      <Trash2 className="h-3.5 w-3.5" aria-hidden />
                    </Button>
                  </div>
                </li>
              );
            })}
          </ul>
        )}
      </CardBody>

      <ChannelDialog open={creating} onOpenChange={setCreating} />
      <ChannelDialog key={editing?.id ?? "none"} channel={editing ?? undefined} open={!!editing} onOpenChange={(o) => !o && setEditing(null)} />
    </Card>
  );
}

function ChannelDialog({ channel, open, onOpenChange }: {
  channel?: NotificationChannel; open: boolean; onOpenChange: (open: boolean) => void;
}) {
  const t = useTranslations("notifications.channels");
  const td = useTranslations("notifications.channels.dialog");
  const tc = useTranslations("common.actions");
  const text = useChannelText();
  const testToast = useTestToast();
  const queryClient = useQueryClient();
  const editing = !!channel;
  const [type, setType] = useState<ChannelType | null>(channel?.type ?? null);
  const [name, setName] = useState(channel?.name ?? "");
  const [enabled, setEnabled] = useState(channel?.enabled ?? true);
  const [target, setTarget] = useState(channel?.type === "EMAIL" ? channel.target : "");
  const [secret, setSecret] = useState("");
  const [testResult, setTestResult] = useState<ChannelTestResult | null>(null);

  const save = useMutation({
    mutationFn: () => {
      const input: ChannelInput = {
        name: name.trim(), type: type!, enabled,
        target: target.trim() || undefined, signingSecret: secret.trim() || undefined,
      };
      return channel ? notificationsApi.updateChannel(channel.id, input) : notificationsApi.createChannel(input);
    },
    onSuccess: async () => {
      notify.success(editing ? td("saved") : td("created"));
      await queryClient.invalidateQueries({ queryKey: ["notifications"] });
      setOpen(false);
    },
    onError: (e) => notify.error(e),
  });
  const test = useMutation({
    mutationFn: () => notificationsApi.testChannel(channel!.id),
    onSuccess: (r) => {
      setTestResult(r);
      testToast(r);
      queryClient.invalidateQueries({ queryKey: ["notifications", "deliveries"] });
    },
    onError: (e) => notify.error(e),
  });

  function setOpen(next: boolean) {
    if (!next && !editing) {
      setType(null); setName(""); setEnabled(true); setTarget(""); setSecret(""); save.reset();
    }
    if (!next) setTestResult(null);
    onOpenChange(next);
  }

  function generateSecret() {
    const bytes = new Uint8Array(24);
    crypto.getRandomValues(bytes);
    setSecret(Array.from(bytes, (b) => b.toString(16).padStart(2, "0")).join(""));
  }

  const typeLabel = type ? text(type, "label") : "";
  const targetRequired = !editing || type === "EMAIL";
  const secretRequired = type === "WEBHOOK" && !editing;
  const canSave = !!type && !!name.trim() && (!targetRequired || !!target.trim()) && (!secretRequired || secret.trim().length >= 16);

  return (
    <Dialog open={open} onOpenChange={setOpen}>
      <DialogContent
        title={channel ? td("titleEdit", { name: channel.name }) : type ? td("titleNew", { type: typeLabel }) : td("titleAdd")}
        description={type ? text(type, "hint") : td("choose")}
        className="max-w-xl"
      >
        {!type ? (
          <div className="grid gap-2 sm:grid-cols-2">
            {CHANNEL_TYPES.map((ct) => (
              <button
                key={ct}
                type="button"
                onClick={() => setType(ct)}
                className="flex items-center gap-3 rounded-xl border border-border p-3 text-start transition-colors hover:border-jade-500/50 hover:bg-surface-2/60 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-jade-400/60 cursor-pointer"
              >
                <ChannelIcon type={ct} />
                <span>
                  <span className="block text-sm font-medium">{text(ct, "label")}</span>
                  <span className="block text-xs text-muted">{text(ct, "targetLabel")}</span>
                </span>
              </button>
            ))}
          </div>
        ) : (
          <form
            className="space-y-4"
            onSubmit={(e) => {
              e.preventDefault();
              if (canSave) save.mutate();
            }}
          >
            {type === "WEBHOOK" && (
              <p className="-mt-2 break-all rounded-md bg-surface-2/60 px-2 py-1 font-mono text-[11px] text-muted" dir="ltr">{WEBHOOK_SIGNATURE_FORMAT}</p>
            )}
            <div>
              <Label htmlFor="channel-name">{td("name")}</Label>
              <Input id="channel-name" required autoFocus maxLength={120} value={name} onChange={(e) => setName(e.target.value)}
                placeholder={type === "EMAIL" ? td("namePlaceholderEmail") : td("namePlaceholder", { type: typeLabel })} />
            </div>
            <div>
              <Label htmlFor="channel-target">{text(type, "targetLabel")}</Label>
              <Input
                id="channel-target"
                type={type === "PAGERDUTY" ? "password" : "text"}
                inputMode={type === "EMAIL" ? "email" : type === "PAGERDUTY" ? "text" : "url"}
                dir="ltr"
                autoComplete="off"
                required={targetRequired}
                value={target}
                onChange={(e) => setTarget(e.target.value)}
                aria-describedby={editing && type !== "EMAIL" ? "channel-target-hint" : undefined}
                placeholder={channel && type !== "EMAIL" ? td("keepPlaceholder", { target: channel.target }) : text(type, "placeholder")}
              />
              {editing && type !== "EMAIL" && <p id="channel-target-hint" className="mt-1 text-xs text-muted">{td("encryptedHint")}</p>}
            </div>
            {type === "WEBHOOK" && (
              <div>
                <Label htmlFor="channel-secret">{td("secret")}</Label>
                <div className="flex gap-2">
                  <Input id="channel-secret" type="text" dir="ltr" autoComplete="off" className="font-mono" value={secret}
                    required={secretRequired} minLength={secretRequired ? 16 : undefined} aria-describedby="channel-secret-hint"
                    onChange={(e) => setSecret(e.target.value)}
                    placeholder={editing ? td("secretPlaceholderEdit") : td("secretPlaceholder")} />
                  <Button type="button" variant="secondary" onClick={generateSecret}><KeyRound className="h-4 w-4" aria-hidden /> {td("generate")}</Button>
                </div>
                <p id="channel-secret-hint" className="mt-1 text-xs text-muted">{td("secretHint")}</p>
              </div>
            )}
            <Toggle id="channel-enabled" checked={enabled} onChange={setEnabled} label={td("enabled")} />

            {testResult && (
              <div role="status" className={cn("rounded-lg border px-3 py-2 text-sm", testResult.success ? "border-jade-500/30 bg-jade-500/10 text-jade-400" : "border-danger/30 bg-danger/10 text-danger")}>
                {testResult.success ? t("testSent", { detail: testResult.detail }) : t("testFailed", { detail: testResult.detail })}
              </div>
            )}
            <div className="flex flex-wrap justify-end gap-2">
              {!editing && <Button type="button" variant="ghost" className="me-auto" onClick={() => setType(null)}>{tc("back")}</Button>}
              {channel && (
                <Button type="button" variant="secondary" className="me-auto" loading={test.isPending}
                  disabled={!channel.enabled} onClick={() => test.mutate()}>
                  <Send className="h-4 w-4" aria-hidden /> {t("test")}
                </Button>
              )}
              <Button type="button" variant="ghost" onClick={() => setOpen(false)}>{tc("cancel")}</Button>
              <Button type="submit" loading={save.isPending} disabled={!canSave}>{editing ? td("save") : td("create")}</Button>
            </div>
          </form>
        )}
      </DialogContent>
    </Dialog>
  );
}
