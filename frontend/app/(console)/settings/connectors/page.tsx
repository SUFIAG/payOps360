"use client";

import { useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useTranslations } from "next-intl";
import * as DialogPrimitive from "@radix-ui/react-dialog";
import { Copy, History, Lock, Pencil, Plug, Plus, Power, X } from "lucide-react";
import { providersApi } from "@/lib/api/endpoints";
import { errorMessage } from "@/lib/api/client";
import { connectorsApi, errorCode } from "@/lib/api/connectors-screening";
import { usePermission } from "@/lib/auth/session";
import { notify } from "@/lib/toast";
import { formatDateTime, formatNumber, timeAgo } from "@/lib/utils";
import { confirmAction } from "@/components/ui/confirm";
import { Dialog, DialogClose, DialogContent } from "@/components/ui/dialog";
import {
  Badge, Button, Card, Empty, ErrorNote, Input, Label, PageHeader, Select, Skeleton, type Tone,
} from "@/components/ui/primitives";
import type {
  ConnectorConnection, ConnectorEnvironment, ConnectorType, ConnectorUpdateInput, WebhookEventStatus,
} from "@/types/api";

const TYPES: ConnectorType[] = ["STRIPE", "CHECKOUT", "TAP"];
const ENVIRONMENTS: ConnectorEnvironment[] = ["SANDBOX", "LIVE"];
const EVENT_STATUSES: WebhookEventStatus[] = ["PROCESSED", "IGNORED", "FAILED", "DUPLICATE"];
const EVENT_TONES: Record<WebhookEventStatus, Tone> = { PROCESSED: "green", IGNORED: "gray", FAILED: "red", DUPLICATE: "blue" };
const MIN_SECRET = 16;
const QUERY_KEY = ["connectors"];

/** Translated message for a known connector error code, else the generic error text. */
function useConnectorError() {
  const t = useTranslations("connectors.errors");
  return (e: unknown) => {
    const code = errorCode(e);
    return code && t.has(code) ? t(code) : errorMessage(e);
  };
}

export default function ConnectorsPage() {
  const t = useTranslations("connectors");
  const canManage = usePermission("CONNECTOR_MANAGE");
  const queryClient = useQueryClient();
  const errorText = useConnectorError();
  const list = useQuery({ queryKey: QUERY_KEY, queryFn: connectorsApi.list, enabled: canManage });
  const [creating, setCreating] = useState(false);
  const [editing, setEditing] = useState<ConnectorConnection | null>(null);
  const [eventsFor, setEventsFor] = useState<ConnectorConnection | null>(null);

  const deactivate = useMutation({
    mutationFn: (c: ConnectorConnection) => connectorsApi.deactivate(c.id),
    onSuccess: (c) => {
      queryClient.invalidateQueries({ queryKey: QUERY_KEY });
      notify.success(t("deactivated", { provider: c.providerName }));
    },
    onError: (e) => notify.error(new Error(errorText(e))),
  });

  const askDeactivate = async (c: ConnectorConnection) => {
    const ok = await confirmAction({
      title: t("confirmDeactivate.title", { provider: c.providerName }),
      description: t("confirmDeactivate.body"),
      confirmLabel: t("confirmDeactivate.action"),
      tone: "danger",
    });
    if (ok) deactivate.mutate(c);
  };

  if (!canManage) {
    return (
      <div>
        <PageHeader title={t("title")} />
        <Card><Empty icon={<Lock className="h-8 w-8" aria-hidden />} title={t("restricted.title")} hint={t("restricted.hint")} /></Card>
      </div>
    );
  }

  return (
    <div className="space-y-6">
      <PageHeader
        title={t("title")}
        subtitle={t("subtitle")}
        actions={<Button onClick={() => setCreating(true)}><Plus className="h-4 w-4" aria-hidden />{t("add")}</Button>}
      />
      <ErrorNote message={list.isError ? errorText(list.error) : null} />

      <Card className="overflow-x-auto">
        {list.isPending ? (
          <div className="space-y-2 p-4">{Array.from({ length: 3 }, (_, i) => <Skeleton key={i} className="h-12 w-full" />)}</div>
        ) : list.data && list.data.length === 0 ? (
          <Empty icon={<Plug className="h-8 w-8" aria-hidden />} title={t("empty.title")} hint={t("empty.hint")} />
        ) : (
          <table className="w-full text-sm">
            <caption className="sr-only">{t("title")}</caption>
            <thead className="text-xs text-muted">
              <tr className="border-b border-border">
                <th scope="col" className="px-4 py-2 text-start font-medium">{t("columns.provider")}</th>
                <th scope="col" className="px-4 py-2 text-start font-medium">{t("columns.status")}</th>
                <th scope="col" className="px-4 py-2 text-start font-medium">{t("columns.webhook")}</th>
                <th scope="col" className="px-4 py-2 text-start font-medium">{t("columns.events24h")}</th>
                <th scope="col" className="px-4 py-2 text-start font-medium">{t("columns.lastEvent")}</th>
                <th scope="col" className="px-4 py-2"><span className="sr-only">{t("columns.actions")}</span></th>
              </tr>
            </thead>
            <tbody>
              {list.data?.map((c) => (
                <tr key={c.id} className="border-b border-border/60 align-top">
                  <td className="px-4 py-3">
                    <div className="font-medium">{c.providerName}</div>
                    <div className="mt-1 flex flex-wrap gap-1.5">
                      <Badge tone="blue">{t(`types.${c.connectorType}`)}</Badge>
                      <Badge tone={c.environment === "LIVE" ? "brass" : "gray"}>{t(`environments.${c.environment}`)}</Badge>
                    </div>
                  </td>
                  <td className="px-4 py-3">
                    <div className="flex flex-col items-start gap-1">
                      <Badge tone={c.active ? "green" : "gray"} dot>{c.active ? t("active") : t("inactive")}</Badge>
                      <span className="text-[11px] text-muted">{c.hasApiKey ? t("apiKeyStored") : t("apiKeyNone")}</span>
                      {c.settleOnCapture && <span className="text-[11px] text-muted">{t("settlesOnCapture")}</span>}
                    </div>
                  </td>
                  <td className="px-4 py-3"><WebhookPath path={c.webhookUrl} /></td>
                  <td className="px-4 py-3"><EventCounts counts={c.eventsLast24h} /></td>
                  <td className="px-4 py-3 text-xs text-muted" title={c.lastEventAt ? formatDateTime(c.lastEventAt) : undefined}>
                    {c.lastEventAt ? timeAgo(c.lastEventAt) : t("never")}
                  </td>
                  <td className="px-4 py-3">
                    <div className="flex justify-end gap-1">
                      <Button size="sm" variant="ghost" onClick={() => setEventsFor(c)} aria-label={t("eventsFor", { provider: c.providerName })}>
                        <History className="h-4 w-4" aria-hidden />
                      </Button>
                      <Button size="sm" variant="ghost" onClick={() => setEditing(c)} aria-label={t("editFor", { provider: c.providerName })}>
                        <Pencil className="h-4 w-4" aria-hidden />
                      </Button>
                      {c.active && (
                        <Button size="sm" variant="ghost" onClick={() => askDeactivate(c)} aria-label={t("deactivateFor", { provider: c.providerName })}
                          loading={deactivate.isPending && deactivate.variables?.id === c.id}>
                          <Power className="h-4 w-4" aria-hidden />
                        </Button>
                      )}
                    </div>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </Card>
      <p className="text-xs text-muted">{t("webhookNote")}</p>

      {creating && <CreateDialog onClose={() => setCreating(false)} />}
      {editing && <EditDialog connection={editing} onClose={() => setEditing(null)} />}
      <EventsDrawer connection={eventsFor} onClose={() => setEventsFor(null)} />
    </div>
  );
}

function WebhookPath({ path }: { path: string }) {
  const t = useTranslations("connectors");
  const copy = async () => {
    try {
      await navigator.clipboard.writeText(path);
      notify.success(t("copied"));
    } catch {
      notify.info(path);
    }
  };
  return (
    <div className="flex items-center gap-1">
      <code className="break-all font-mono text-xs" dir="ltr">{path}</code>
      <Button size="sm" variant="ghost" onClick={copy} aria-label={t("copyWebhook")}>
        <Copy className="h-3.5 w-3.5" aria-hidden />
      </Button>
    </div>
  );
}

function EventCounts({ counts }: { counts: ConnectorConnection["eventsLast24h"] }) {
  const t = useTranslations("connectors");
  const present = EVENT_STATUSES.filter((s) => (counts[s] ?? 0) > 0);
  if (present.length === 0) return <span className="text-xs text-muted">{t("noEvents")}</span>;
  return (
    <div className="flex flex-wrap gap-1">
      {present.map((s) => (
        <Badge key={s} tone={EVENT_TONES[s]}><span className="ltr-nums">{formatNumber(counts[s] ?? 0)}</span> {t(`eventStatus.${s}`)}</Badge>
      ))}
    </div>
  );
}

function Toggle({ id, checked, onChange, label, hint }: { id: string; checked: boolean; onChange: (v: boolean) => void; label: string; hint?: string }) {
  return (
    <div className="flex items-start gap-3">
      <input id={id} type="checkbox" className="mt-1 h-4 w-4 accent-jade-600" checked={checked} onChange={(e) => onChange(e.target.checked)}
        aria-describedby={hint ? `${id}-hint` : undefined} />
      <div>
        <label htmlFor={id} className="text-sm font-medium">{label}</label>
        {hint && <p id={`${id}-hint`} className="text-xs text-muted">{hint}</p>}
      </div>
    </div>
  );
}

function CreateDialog({ onClose }: { onClose: () => void }) {
  const t = useTranslations("connectors");
  const tc = useTranslations("common.actions");
  const queryClient = useQueryClient();
  const errorText = useConnectorError();
  const providers = useQuery({ queryKey: ["providers"], queryFn: providersApi.list });
  const [providerCode, setProviderCode] = useState("");
  const [connectorType, setConnectorType] = useState<ConnectorType>("STRIPE");
  const [environment, setEnvironment] = useState<ConnectorEnvironment>("SANDBOX");
  const [webhookSecret, setWebhookSecret] = useState("");
  const [apiKey, setApiKey] = useState("");
  const [settleOnCapture, setSettleOnCapture] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const create = useMutation({
    mutationFn: connectorsApi.create,
    onSuccess: (c) => {
      queryClient.invalidateQueries({ queryKey: QUERY_KEY });
      notify.success(t("created", { provider: c.providerName }));
      onClose();
    },
    onError: (e) => setError(errorText(e)),
  });

  const secretTooShort = webhookSecret.trim().length > 0 && webhookSecret.trim().length < MIN_SECRET;
  const submit = (e: React.FormEvent) => {
    e.preventDefault();
    setError(null);
    create.mutate({
      providerCode, connectorType, environment, webhookSecret: webhookSecret.trim(),
      apiKey: apiKey.trim() || undefined, settleOnCapture,
    });
  };

  return (
    <Dialog open onOpenChange={(o) => !o && onClose()}>
      <DialogContent title={t("create.title")} description={t("create.description")}>
        <form onSubmit={submit} className="space-y-4">
          <div>
            <Label htmlFor="con-provider">{t("fields.provider")}</Label>
            <Select id="con-provider" value={providerCode} onChange={(e) => setProviderCode(e.target.value)} required aria-required>
              <option value="">{t("fields.providerPlaceholder")}</option>
              {(providers.data ?? []).map((p) => <option key={p.code} value={p.code}>{p.name}</option>)}
            </Select>
          </div>
          <div className="grid gap-4 sm:grid-cols-2">
            <div>
              <Label htmlFor="con-type">{t("fields.connectorType")}</Label>
              <Select id="con-type" value={connectorType} onChange={(e) => setConnectorType(e.target.value as ConnectorType)}>
                {TYPES.map((v) => <option key={v} value={v}>{t(`types.${v}`)}</option>)}
              </Select>
            </div>
            <div>
              <Label htmlFor="con-env">{t("fields.environment")}</Label>
              <Select id="con-env" value={environment} onChange={(e) => setEnvironment(e.target.value as ConnectorEnvironment)}>
                {ENVIRONMENTS.map((v) => <option key={v} value={v}>{t(`environments.${v}`)}</option>)}
              </Select>
            </div>
          </div>
          <div>
            <Label htmlFor="con-secret">{t("fields.webhookSecret")}</Label>
            <Input id="con-secret" type="password" autoComplete="new-password" value={webhookSecret} required aria-required maxLength={500}
              onChange={(e) => setWebhookSecret(e.target.value)} aria-describedby="con-secret-hint" dir="ltr" />
            <p id="con-secret-hint" className={secretTooShort ? "mt-1 text-xs text-danger" : "mt-1 text-xs text-muted"}>
              {t("fields.webhookSecretHint", { min: MIN_SECRET })}
            </p>
          </div>
          <div>
            <Label htmlFor="con-key">{t("fields.apiKey")}</Label>
            <Input id="con-key" type="password" autoComplete="new-password" value={apiKey} maxLength={500}
              onChange={(e) => setApiKey(e.target.value)} aria-describedby="con-key-hint" dir="ltr" />
            <p id="con-key-hint" className="mt-1 text-xs text-muted">{t("fields.apiKeyHint")}</p>
          </div>
          <Toggle id="con-settle" checked={settleOnCapture} onChange={setSettleOnCapture} label={t("fields.settleOnCapture")} hint={t("fields.settleOnCaptureHint")} />
          <ErrorNote message={error} />
          <div className="flex justify-end gap-2">
            <DialogClose asChild><Button type="button" variant="ghost">{tc("cancel")}</Button></DialogClose>
            <Button type="submit" loading={create.isPending}
              disabled={!providerCode || webhookSecret.trim().length < MIN_SECRET || create.isPending}>
              {tc("create")}
            </Button>
          </div>
        </form>
      </DialogContent>
    </Dialog>
  );
}

function EditDialog({ connection, onClose }: { connection: ConnectorConnection; onClose: () => void }) {
  const t = useTranslations("connectors");
  const tc = useTranslations("common.actions");
  const queryClient = useQueryClient();
  const errorText = useConnectorError();
  const [webhookSecret, setWebhookSecret] = useState("");
  const [apiKey, setApiKey] = useState("");
  const [removeApiKey, setRemoveApiKey] = useState(false);
  const [environment, setEnvironment] = useState<ConnectorEnvironment>(connection.environment);
  const [active, setActive] = useState(connection.active);
  const [settleOnCapture, setSettleOnCapture] = useState(connection.settleOnCapture);
  const [error, setError] = useState<string | null>(null);

  const update = useMutation({
    mutationFn: (input: ConnectorUpdateInput) => connectorsApi.update(connection.id, input),
    onSuccess: (c) => {
      queryClient.invalidateQueries({ queryKey: QUERY_KEY });
      notify.success(t("updated", { provider: c.providerName }));
      onClose();
    },
    onError: (e) => setError(errorText(e)),
  });

  const secretTooShort = webhookSecret.trim().length > 0 && webhookSecret.trim().length < MIN_SECRET;
  const submit = (e: React.FormEvent) => {
    e.preventDefault();
    setError(null);
    const input: ConnectorUpdateInput = {};
    if (webhookSecret.trim()) input.webhookSecret = webhookSecret.trim();
    if (removeApiKey) input.apiKey = "";
    else if (apiKey.trim()) input.apiKey = apiKey.trim();
    if (environment !== connection.environment) input.environment = environment;
    if (active !== connection.active) input.active = active;
    if (settleOnCapture !== connection.settleOnCapture) input.settleOnCapture = settleOnCapture;
    update.mutate(input);
  };

  return (
    <Dialog open onOpenChange={(o) => !o && onClose()}>
      <DialogContent title={t("edit.title", { provider: connection.providerName })} description={t("edit.description")}>
        <form onSubmit={submit} className="space-y-4">
          <div>
            <Label htmlFor="con-edit-env">{t("fields.environment")}</Label>
            <Select id="con-edit-env" value={environment} onChange={(e) => setEnvironment(e.target.value as ConnectorEnvironment)}>
              {ENVIRONMENTS.map((v) => <option key={v} value={v}>{t(`environments.${v}`)}</option>)}
            </Select>
          </div>
          <div>
            <Label htmlFor="con-edit-secret">{t("fields.rotateSecret")}</Label>
            <Input id="con-edit-secret" type="password" autoComplete="new-password" value={webhookSecret} maxLength={500}
              onChange={(e) => setWebhookSecret(e.target.value)} placeholder={t("fields.keepCurrent")} aria-describedby="con-edit-secret-hint" dir="ltr" />
            <p id="con-edit-secret-hint" className={secretTooShort ? "mt-1 text-xs text-danger" : "mt-1 text-xs text-muted"}>
              {t("fields.webhookSecretHint", { min: MIN_SECRET })}
            </p>
          </div>
          <div>
            <Label htmlFor="con-edit-key">{t("fields.rotateApiKey")}</Label>
            <Input id="con-edit-key" type="password" autoComplete="new-password" value={apiKey} maxLength={500} disabled={removeApiKey}
              onChange={(e) => setApiKey(e.target.value)} placeholder={t("fields.keepCurrent")} dir="ltr" />
            <div className="mt-1 flex flex-wrap items-center justify-between gap-2 text-xs text-muted">
              <span>{connection.hasApiKey ? t("apiKeyStored") : t("apiKeyNone")}</span>
              {connection.hasApiKey && (
                <Button type="button" size="sm" variant={removeApiKey ? "secondary" : "ghost"} aria-pressed={removeApiKey}
                  onClick={() => { setRemoveApiKey((v) => !v); setApiKey(""); }}>
                  {removeApiKey ? t("fields.keepApiKey") : t("fields.removeApiKey")}
                </Button>
              )}
            </div>
            {removeApiKey && <p className="mt-1 text-xs text-warning">{t("fields.removeApiKeyNote")}</p>}
          </div>
          <Toggle id="con-edit-active" checked={active} onChange={setActive} label={t("fields.active")} hint={t("fields.activeHint")} />
          <Toggle id="con-edit-settle" checked={settleOnCapture} onChange={setSettleOnCapture} label={t("fields.settleOnCapture")} hint={t("fields.settleOnCaptureHint")} />
          <ErrorNote message={error} />
          <div className="flex justify-end gap-2">
            <DialogClose asChild><Button type="button" variant="ghost">{tc("cancel")}</Button></DialogClose>
            <Button type="submit" loading={update.isPending} disabled={secretTooShort || update.isPending}>{tc("save")}</Button>
          </div>
        </form>
      </DialogContent>
    </Dialog>
  );
}

function EventsDrawer({ connection, onClose }: { connection: ConnectorConnection | null; onClose: () => void }) {
  const t = useTranslations("connectors");
  const events = useQuery({
    queryKey: ["connectors", "events", connection?.id],
    queryFn: () => connectorsApi.events(connection!.id, 100),
    enabled: !!connection,
  });
  return (
    <DialogPrimitive.Root open={!!connection} onOpenChange={(o) => !o && onClose()}>
      <DialogPrimitive.Portal>
        <DialogPrimitive.Overlay className="fixed inset-0 z-40 bg-ink-950/50 backdrop-blur-[2px] data-[state=open]:animate-in data-[state=open]:fade-in-0" />
        <DialogPrimitive.Content className="fixed inset-y-0 end-0 z-50 flex w-full max-w-xl flex-col border-s border-jade-500/20 bg-[var(--bg)] shadow-2xl data-[state=open]:animate-in data-[state=open]:slide-in-from-right rtl:data-[state=open]:slide-in-from-left">
          <div className="flex items-center justify-between border-b border-border px-5 py-3">
            <div>
              <DialogPrimitive.Title className="font-display font-semibold">{t("events.title")}</DialogPrimitive.Title>
              <DialogPrimitive.Description className="text-xs text-muted">{connection?.providerName}</DialogPrimitive.Description>
            </div>
            <DialogPrimitive.Close className="cursor-pointer rounded-md p-1.5 text-muted hover:text-foreground" aria-label={t("events.close")}>
              <X className="h-4 w-4" aria-hidden />
            </DialogPrimitive.Close>
          </div>
          <div className="flex-1 overflow-y-auto px-5 py-4">
            <ErrorNote message={events.isError ? errorMessage(events.error) : null} />
            {events.isPending ? (
              <div className="space-y-2">{Array.from({ length: 6 }, (_, i) => <Skeleton key={i} className="h-10 w-full" />)}</div>
            ) : events.data && events.data.length === 0 ? (
              <Empty title={t("events.empty")} />
            ) : (
              <ul className="space-y-2">
                {events.data?.map((ev) => (
                  <li key={ev.id} className="rounded-lg border border-border p-3 text-sm">
                    <div className="flex flex-wrap items-center justify-between gap-2">
                      <span className="font-mono text-xs" dir="ltr">{ev.eventType}</span>
                      <Badge tone={EVENT_TONES[ev.status] ?? "gray"}>{t(`eventStatus.${ev.status}`)}</Badge>
                    </div>
                    <div className="mt-1 flex flex-wrap justify-between gap-2 text-xs text-muted">
                      <span className="font-mono" dir="ltr">{ev.externalEventId}</span>
                      <span>{formatDateTime(ev.receivedAt)}</span>
                    </div>
                    {ev.detail && <p className="mt-1 text-xs text-muted">{ev.detail}</p>}
                  </li>
                ))}
              </ul>
            )}
          </div>
        </DialogPrimitive.Content>
      </DialogPrimitive.Portal>
    </DialogPrimitive.Root>
  );
}
