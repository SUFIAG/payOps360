"use client";

import { useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useTranslations } from "next-intl";
import { AlertTriangle, Copy, KeyRound, Lock, Plus, RefreshCw, Send, Trash2, Webhook } from "lucide-react";
import { developerApi, type WebhookEndpoint } from "@/lib/api/developer";
import { errorMessage } from "@/lib/api/client";
import { usePermission } from "@/lib/auth/session";
import { notify } from "@/lib/toast";
import { confirmAction } from "@/components/ui/confirm";
import { Dialog, DialogContent } from "@/components/ui/dialog";
import { Badge, Button, Card, CardBody, CardHeader, Empty, ErrorNote, Input, Label, PageHeader, Select, Skeleton } from "@/components/ui/primitives";
import { formatDateTime } from "@/lib/utils";

async function copy(value: string, done: string) {
  try {
    await navigator.clipboard.writeText(value);
    notify.success(done);
  } catch (e) {
    notify.error(e);
  }
}

export default function DeveloperSettingsPage() {
  const t = useTranslations("developer");
  const canManage = usePermission("DEVELOPER_MANAGE");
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
      <PageHeader title={t("title")} subtitle={t("subtitle")} />
      <div className="grid gap-6 lg:grid-cols-3">
        <div className="space-y-6 lg:col-span-2">
          <ApiKeysCard />
          <WebhooksCard />
        </div>
        <DocsCard />
      </div>
    </div>
  );
}

/** One-time secret display (API key or webhook signing secret). */
function SecretDialog({ secret, title, onClose }: { secret: string | null; title: string; onClose: () => void }) {
  const t = useTranslations("developer.secret");
  const tc = useTranslations("common");
  return (
    <Dialog open={secret !== null} onOpenChange={(open) => { if (!open) onClose(); }}>
      {secret && (
        <DialogContent title={title} description={t("description")}>
          <div className="space-y-4">
            <p role="note" className="flex gap-2 rounded-lg border border-warning/30 bg-warning/10 px-3 py-2 text-xs text-warning">
              <AlertTriangle className="mt-0.5 h-3.5 w-3.5 shrink-0" aria-hidden /> {t("warning")}
            </p>
            <Input dir="ltr" readOnly value={secret} aria-label={title} className="font-mono text-xs" onFocus={(e) => e.currentTarget.select()} />
            <div className="flex justify-end gap-2">
              <Button variant="secondary" onClick={() => copy(secret, tc("toast.copied"))}><Copy className="h-4 w-4" aria-hidden /> {t("copy")}</Button>
              <Button onClick={onClose}>{t("done")}</Button>
            </div>
          </div>
        </DialogContent>
      )}
    </Dialog>
  );
}

// ------------------------------------------------------------------ API keys

function ApiKeysCard() {
  const t = useTranslations("developer.keys");
  const queryClient = useQueryClient();
  const keys = useQuery({ queryKey: ["developer", "keys"], queryFn: developerApi.keys });
  const scopes = useQuery({ queryKey: ["developer", "scopes"], queryFn: developerApi.scopes });
  const [open, setOpen] = useState(false);
  const [name, setName] = useState("");
  const [chosen, setChosen] = useState<string[]>(["PAYMENT_READ"]);
  const [expiry, setExpiry] = useState("365");
  const [secret, setSecret] = useState<string | null>(null);
  const refresh = () => queryClient.invalidateQueries({ queryKey: ["developer", "keys"] });

  const create = useMutation({
    mutationFn: () => developerApi.createKey({ name: name.trim(), scopes: chosen, expiresInDays: expiry ? Number(expiry) : undefined }),
    onSuccess: (created) => { setOpen(false); setName(""); setSecret(created.secret); void refresh(); },
    onError: (e) => notify.error(e),
  });
  const revoke = useMutation({
    mutationFn: developerApi.revokeKey,
    onSuccess: () => { notify.success(t("revoked")); void refresh(); },
    onError: (e) => notify.error(e),
  });

  const askRevoke = async (id: string, keyName: string) => {
    const ok = await confirmAction({ title: t("revokeConfirm.title"), description: t("revokeConfirm.body", { name: keyName }), confirmLabel: t("revokeConfirm.action"), tone: "danger" });
    if (ok) revoke.mutate(id);
  };
  const toggle = (scope: string) => setChosen((c) => (c.includes(scope) ? c.filter((s) => s !== scope) : [...c, scope]));

  return (
    <Card>
      <CardHeader icon={<KeyRound className="h-4 w-4" aria-hidden />} title={t("title")} subtitle={t("subtitle")}
        actions={<Button size="sm" onClick={() => setOpen(true)}><Plus className="h-4 w-4" aria-hidden /> {t("create")}</Button>} />
      <CardBody>
        {keys.isError && <ErrorNote message={errorMessage(keys.error)} />}
        {!keys.data ? <Skeleton className="h-24" /> : keys.data.length === 0 ? <Empty title={t("empty")} hint={t("emptyHint")} /> : (
          <div className="overflow-x-auto">
            <table className="w-full text-sm">
              <thead className="text-xs text-muted">
                <tr><th className="py-2 text-start">{t("name")}</th><th className="text-start">{t("key")}</th><th className="text-start">{t("scopes")}</th><th className="text-start">{t("lastUsed")}</th><th className="text-start">{t("status")}</th><th /></tr>
              </thead>
              <tbody>
                {keys.data.map((k) => (
                  <tr key={k.id} className="border-t border-border align-top">
                    <td className="py-2">{k.name}<div className="text-xs text-muted">{k.createdBy}</div></td>
                    <td><code dir="ltr" className="font-mono text-xs">{k.prefix}…</code></td>
                    <td className="max-w-56 text-xs">{k.scopes.join(", ")}</td>
                    <td className="ltr-nums text-xs">{k.lastUsedAt ? formatDateTime(k.lastUsedAt) : t("never")}</td>
                    <td>
                      <Badge tone={k.active ? "green" : "gray"} dot>{k.active ? t("active") : k.revokedAt ? t("revokedBadge") : t("expired")}</Badge>
                      {k.expiresAt && k.active && <div className="ltr-nums mt-1 text-xs text-muted">{t("expires", { date: formatDateTime(k.expiresAt) })}</div>}
                    </td>
                    <td className="text-end">
                      {k.active && <Button size="sm" variant="danger" onClick={() => askRevoke(k.id, k.name)}>{t("revoke")}</Button>}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </CardBody>

      <Dialog open={open} onOpenChange={setOpen}>
        <DialogContent title={t("createTitle")} description={t("createHint")}>
          <form className="space-y-4" onSubmit={(e) => { e.preventDefault(); create.mutate(); }}>
            <div>
              <Label htmlFor="key-name">{t("name")}</Label>
              <Input id="key-name" value={name} maxLength={80} required onChange={(e) => setName(e.target.value)} placeholder={t("namePlaceholder")} />
            </div>
            <fieldset>
              <legend className="text-sm font-medium">{t("scopes")}</legend>
              <p className="text-xs text-muted">{t("scopesHint")}</p>
              <div className="mt-2 grid gap-1.5 sm:grid-cols-2">
                {(scopes.data ?? []).map((s) => (
                  <label key={s} className="flex items-center gap-2 text-sm">
                    <input type="checkbox" checked={chosen.includes(s)} onChange={() => toggle(s)} /> <span dir="ltr" className="font-mono text-xs">{s}</span>
                  </label>
                ))}
              </div>
            </fieldset>
            <div>
              <Label htmlFor="key-expiry">{t("expiry")}</Label>
              <Select id="key-expiry" value={expiry} onChange={(e) => setExpiry(e.target.value)}>
                <option value="30">{t("days", { count: 30 })}</option>
                <option value="90">{t("days", { count: 90 })}</option>
                <option value="365">{t("days", { count: 365 })}</option>
                <option value="">{t("noExpiry")}</option>
              </Select>
            </div>
            <div className="flex justify-end">
              <Button type="submit" loading={create.isPending} disabled={!name.trim() || chosen.length === 0}>{t("create")}</Button>
            </div>
          </form>
        </DialogContent>
      </Dialog>
      <SecretDialog secret={secret} title={t("secretTitle")} onClose={() => setSecret(null)} />
    </Card>
  );
}

// ------------------------------------------------------------------ Webhooks

function WebhooksCard() {
  const t = useTranslations("developer.webhooks");
  const queryClient = useQueryClient();
  const endpoints = useQuery({ queryKey: ["developer", "webhooks"], queryFn: developerApi.endpoints });
  const types = useQuery({ queryKey: ["developer", "event-types"], queryFn: developerApi.eventTypes });
  const [open, setOpen] = useState(false);
  const [url, setUrl] = useState("");
  const [description, setDescription] = useState("");
  const [events, setEvents] = useState<string[]>([]);
  const [secret, setSecret] = useState<string | null>(null);
  const refresh = () => queryClient.invalidateQueries({ queryKey: ["developer", "webhooks"] });

  const create = useMutation({
    mutationFn: () => developerApi.createEndpoint({ url: url.trim(), description: description.trim() || undefined, eventTypes: events }),
    onSuccess: (created) => { setOpen(false); setUrl(""); setDescription(""); setEvents([]); setSecret(created.secret); void refresh(); },
    onError: (e) => notify.error(e),
  });
  const toggle = (type: string) => setEvents((c) => (c.includes(type) ? c.filter((s) => s !== type) : [...c, type]));

  return (
    <Card>
      <CardHeader icon={<Webhook className="h-4 w-4" aria-hidden />} title={t("title")} subtitle={t("subtitle")}
        actions={<Button size="sm" onClick={() => setOpen(true)}><Plus className="h-4 w-4" aria-hidden /> {t("add")}</Button>} />
      <CardBody className="space-y-4">
        {endpoints.isError && <ErrorNote message={errorMessage(endpoints.error)} />}
        {!endpoints.data ? <Skeleton className="h-24" /> : endpoints.data.length === 0 ? <Empty title={t("empty")} hint={t("emptyHint")} />
          : endpoints.data.map((e) => <EndpointRow key={e.id} endpoint={e} onSecret={setSecret} />)}
      </CardBody>

      <Dialog open={open} onOpenChange={setOpen}>
        <DialogContent title={t("addTitle")} description={t("addHint")}>
          <form className="space-y-4" onSubmit={(e) => { e.preventDefault(); create.mutate(); }}>
            <div>
              <Label htmlFor="wh-url">{t("url")}</Label>
              <Input id="wh-url" dir="ltr" type="url" required maxLength={500} value={url} onChange={(e) => setUrl(e.target.value)} placeholder="https://example.com/payops/webhooks" />
            </div>
            <div>
              <Label htmlFor="wh-desc">{t("description")}</Label>
              <Input id="wh-desc" maxLength={200} value={description} onChange={(e) => setDescription(e.target.value)} />
            </div>
            <fieldset>
              <legend className="text-sm font-medium">{t("events")}</legend>
              <div className="mt-2 grid gap-1.5 sm:grid-cols-2">
                {(types.data ?? []).map((type) => (
                  <label key={type} className="flex items-center gap-2 text-sm">
                    <input type="checkbox" checked={events.includes(type)} onChange={() => toggle(type)} /> <span dir="ltr" className="font-mono text-xs">{type}</span>
                  </label>
                ))}
              </div>
            </fieldset>
            <div className="flex justify-end">
              <Button type="submit" loading={create.isPending} disabled={!url.trim() || events.length === 0}>{t("add")}</Button>
            </div>
          </form>
        </DialogContent>
      </Dialog>
      <SecretDialog secret={secret} title={t("secretTitle")} onClose={() => setSecret(null)} />
    </Card>
  );
}

function EndpointRow({ endpoint, onSecret }: { endpoint: WebhookEndpoint; onSecret: (s: string) => void }) {
  const t = useTranslations("developer.webhooks");
  const queryClient = useQueryClient();
  const [showLog, setShowLog] = useState(false);
  const log = useQuery({ queryKey: ["developer", "deliveries", endpoint.id], queryFn: () => developerApi.deliveries(endpoint.id), enabled: showLog });
  const refresh = () => queryClient.invalidateQueries({ queryKey: ["developer"] });

  const test = useMutation({
    mutationFn: () => developerApi.test(endpoint.id),
    onSuccess: (r) => (r.success ? notify.success(t("testOk")) : notify.error(new Error(t("testFailed", { detail: r.detail })))),
    onError: (e) => notify.error(e),
  });
  const toggle = useMutation({
    mutationFn: () => developerApi.updateEndpoint(endpoint.id, { url: endpoint.url, description: endpoint.description, eventTypes: endpoint.eventTypes, active: !endpoint.active }),
    onSuccess: () => void refresh(),
    onError: (e) => notify.error(e),
  });
  const rotate = useMutation({
    mutationFn: () => developerApi.rotateSecret(endpoint.id),
    onSuccess: (r) => onSecret(r.secret),
    onError: (e) => notify.error(e),
  });
  const remove = useMutation({
    mutationFn: () => developerApi.deleteEndpoint(endpoint.id),
    onSuccess: () => { notify.success(t("deleted")); void refresh(); },
    onError: (e) => notify.error(e),
  });
  const retry = useMutation({
    mutationFn: developerApi.retry,
    onSuccess: () => void log.refetch(),
    onError: (e) => notify.error(e),
  });

  const askRotate = async () => {
    if (await confirmAction({ title: t("rotateConfirm.title"), description: t("rotateConfirm.body"), confirmLabel: t("rotateConfirm.action"), tone: "danger" })) rotate.mutate();
  };
  const askDelete = async () => {
    if (await confirmAction({ title: t("deleteConfirm.title"), description: t("deleteConfirm.body"), confirmLabel: t("deleteConfirm.action"), tone: "danger" })) remove.mutate();
  };

  return (
    <div className="rounded-lg border border-border p-3">
      <div className="flex flex-wrap items-start justify-between gap-2">
        <div className="min-w-0">
          <code dir="ltr" className="block truncate font-mono text-xs">{endpoint.url}</code>
          {endpoint.description && <p className="text-xs text-muted">{endpoint.description}</p>}
          <p dir="ltr" className="mt-1 text-xs text-muted">{endpoint.eventTypes.join(", ")}</p>
        </div>
        <Badge tone={endpoint.active ? "green" : "gray"} dot>{endpoint.active ? t("active") : t("paused")}</Badge>
      </div>
      <div className="mt-3 flex flex-wrap gap-2">
        <Button size="sm" variant="secondary" onClick={() => test.mutate()} loading={test.isPending}><Send className="h-3.5 w-3.5" aria-hidden /> {t("test")}</Button>
        <Button size="sm" variant="secondary" onClick={() => toggle.mutate()} loading={toggle.isPending}>{endpoint.active ? t("pause") : t("resume")}</Button>
        <Button size="sm" variant="secondary" onClick={askRotate} loading={rotate.isPending}><RefreshCw className="h-3.5 w-3.5" aria-hidden /> {t("rotate")}</Button>
        <Button size="sm" variant="secondary" onClick={() => setShowLog((v) => !v)}>{showLog ? t("hideLog") : t("showLog")}</Button>
        <Button size="sm" variant="danger" onClick={askDelete} loading={remove.isPending}><Trash2 className="h-3.5 w-3.5" aria-hidden /> {t("delete")}</Button>
      </div>
      {showLog && (
        <div className="mt-3 overflow-x-auto">
          {!log.data ? <Skeleton className="h-16" /> : log.data.length === 0 ? <p className="text-xs text-muted">{t("noDeliveries")}</p> : (
            <table className="w-full text-xs">
              <thead className="text-muted"><tr><th className="py-1 text-start">{t("event")}</th><th className="text-start">{t("subject")}</th><th className="text-start">{t("status")}</th><th className="text-start">{t("attempts")}</th><th className="text-start">{t("created")}</th><th /></tr></thead>
              <tbody>
                {log.data.map((d) => (
                  <tr key={d.id} className="border-t border-border">
                    <td dir="ltr" className="py-1 font-mono">{d.eventType}</td>
                    <td dir="ltr" className="font-mono">{d.subjectReference}</td>
                    <td>
                      <Badge tone={d.status === "DELIVERED" ? "green" : d.status === "DEAD" ? "red" : "amber"}>{t(`deliveryStatus.${d.status}`)}</Badge>
                      {d.lastError && <div className="mt-0.5 max-w-48 truncate text-muted" title={d.lastError}>{d.lastError}</div>}
                    </td>
                    <td className="ltr-nums">{d.attempts}</td>
                    <td className="ltr-nums">{formatDateTime(d.createdAt)}</td>
                    <td className="text-end">{d.status !== "DELIVERED" && <Button size="sm" variant="secondary" onClick={() => retry.mutate(d.id)}>{t("retry")}</Button>}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          )}
        </div>
      )}
    </div>
  );
}

// ------------------------------------------------------------------ Docs

function DocsCard() {
  const t = useTranslations("developer.docs");
  return (
    <Card>
      <CardHeader title={t("title")} />
      <CardBody className="space-y-4 text-sm">
        <div>
          <p className="font-medium">{t("authTitle")}</p>
          <p className="text-xs text-muted">{t("authBody")}</p>
          <code dir="ltr" className="mt-1 block rounded-lg border border-border bg-surface-2 px-3 py-2 font-mono text-xs">Authorization: Bearer pok_…</code>
        </div>
        <div>
          <p className="font-medium">{t("verifyTitle")}</p>
          <p className="text-xs text-muted">{t("verifyBody")}</p>
          <pre dir="ltr" className="mt-1 overflow-x-auto rounded-lg border border-border bg-surface-2 px-3 py-2 font-mono text-[11px]">{`X-PayOps-Signature: t=<ts>,v1=<hex>
expected = HMAC_SHA256(secret, ts + "." + rawBody)`}</pre>
        </div>
        <div>
          <p className="font-medium">{t("retryTitle")}</p>
          <p className="text-xs text-muted">{t("retryBody")}</p>
        </div>
      </CardBody>
    </Card>
  );
}
