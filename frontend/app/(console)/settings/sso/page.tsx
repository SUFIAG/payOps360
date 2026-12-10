"use client";

import { useState, useSyncExternalStore } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useTranslations } from "next-intl";
import { AlertTriangle, Copy, KeyRound, Lock, PlugZap, ShieldCheck, Users, X } from "lucide-react";
import { ssoAdminApi } from "@/lib/api/sso";
import { ApiRequestError, errorMessage } from "@/lib/api/client";
import { usePermission } from "@/lib/auth/session";
import { notify } from "@/lib/toast";
import { confirmAction } from "@/components/ui/confirm";
import { Dialog, DialogContent } from "@/components/ui/dialog";
import { useEnumLabel } from "@/components/ui/enum-label";
import { Badge, Button, Card, CardBody, CardHeader, Empty, ErrorNote, Input, Label, PageHeader, Select, Skeleton } from "@/components/ui/primitives";
import { formatDateTime } from "@/lib/utils";
import type { IssuedScimToken, Role, SsoConnectionTest, SsoSettings, SsoSettingsInput } from "@/types/api";

type SsoRole = Exclude<Role, "ADMIN">;
const ROLES: SsoRole[] = ["ANALYST", "SUPPORT", "AUDITOR", "OPERATIONS_MANAGER"];
const DOMAIN = /^(?=.{1,253}$)([a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?\.)+[a-z]{2,63}$/;

/** Translated message for the SSO set-up error codes (sso.errors.<CODE>), else the generic one. */
function useSsoError() {
  const t = useTranslations("sso.errors");
  return (e: unknown) => (e instanceof ApiRequestError && t.has(e.error.code) ? t(e.error.code) : errorMessage(e));
}

async function copy(value: string, done: string) {
  try {
    await navigator.clipboard.writeText(value);
    notify.success(done);
  } catch (e) {
    notify.error(e);
  }
}

export default function SsoSettingsPage() {
  const t = useTranslations("sso");
  const canManage = usePermission("SSO_MANAGE");
  const settings = useQuery({ queryKey: ["sso", "settings"], queryFn: ssoAdminApi.get, enabled: canManage });

  if (!canManage) {
    return (
      <div>
        <PageHeader title={t("title")} />
        <Card><Empty icon={<Lock className="h-8 w-8" aria-hidden />} title={t("restricted.title")} hint={t("restricted.hint")} /></Card>
      </div>
    );
  }

  const s = settings.data;
  return (
    <div className="space-y-6">
      <PageHeader title={t("title")} subtitle={t("subtitle")} />
      {settings.isError && <ErrorNote message={errorMessage(settings.error)} />}
      <div className="grid gap-6 lg:grid-cols-3">
        <div className="space-y-6 lg:col-span-2">
          {!s ? <Card><CardBody><Skeleton className="h-96" /></CardBody></Card> : <><OidcCard key={s.updatedAt ?? "new"} settings={s} /><SamlCard key={"saml" + (s.updatedAt ?? "new")} settings={s} /></>}
          {!s ? <Card><CardBody><Skeleton className="h-40" /></CardBody></Card> : <ScimCard settings={s} />}
        </div>
        <SetupHelp />
      </div>
    </div>
  );
}

// ------------------------------------------------------------------ OIDC

function OidcCard({ settings }: { settings: SsoSettings }) {
  const t = useTranslations("sso");
  const tc = useTranslations("common");
  const roleLabel = useEnumLabel();
  const ssoError = useSsoError();
  const queryClient = useQueryClient();
  const [issuer, setIssuer] = useState(settings.issuer ?? "");
  const [clientId, setClientId] = useState(settings.clientId ?? "");
  const [clientSecret, setClientSecret] = useState("");
  const [domains, setDomains] = useState<string[]>(settings.emailDomains);
  const [enforced, setEnforced] = useState(settings.enforced);
  const [jit, setJit] = useState(settings.jitProvisioning);
  const [defaultRole, setDefaultRole] = useState<SsoRole>(settings.defaultRole === "ADMIN" ? "ANALYST" : settings.defaultRole);
  const [active, setActive] = useState(settings.configured ? settings.active : true);
  const [error, setError] = useState<string | null>(null);
  const [testResult, setTestResult] = useState<SsoConnectionTest | null>(null);

  const save = useMutation({
    mutationFn: (input: SsoSettingsInput) => ssoAdminApi.update(input),
    onSuccess: (data) => {
      queryClient.setQueryData(["sso", "settings"], data);
      notify.success(t("oidc.saved"));
    },
    onError: (e) => setError(ssoError(e)),
  });

  const test = useMutation({
    mutationFn: () => ssoAdminApi.test(issuer.trim()),
    onMutate: () => setTestResult(null),
    onSuccess: setTestResult,
    onError: (e) => notify.error(e),
  });

  const submit = async () => {
    setError(null);
    if (domains.length === 0) {
      setError(t("errors.SSO_DOMAINS_REQUIRED"));
      return;
    }
    if (enforced && !settings.enforced) {
      const ok = await confirmAction({ title: t("oidc.enforceConfirm.title"), description: t("oidc.enforceConfirm.body"), confirmLabel: t("oidc.enforceConfirm.action") });
      if (!ok) return;
    }
    save.mutate({
      issuer: issuer.trim(), clientId: clientId.trim(), clientSecret: clientSecret.trim() || undefined, emailDomains: domains,
      enforced: active && enforced, jitProvisioning: jit, defaultRole, active, protocol: "OIDC",
    });
  };

  return (
    <Card>
      <CardHeader icon={<KeyRound className="h-4 w-4" aria-hidden />} title={t("oidc.title")} subtitle={t("oidc.subtitle")}
        actions={settings.configured
          ? <Badge tone={settings.active ? "green" : "gray"} dot>{settings.active ? t("oidc.statusActive") : t("oidc.statusInactive")}</Badge>
          : <Badge tone="amber">{t("oidc.statusNotConfigured")}</Badge>} />
      <CardBody>
        <form onSubmit={(e) => { e.preventDefault(); void submit(); }} className="space-y-5">
          <div>
            <Label htmlFor="sso-redirect">{t("oidc.redirectUri")}</Label>
            <div className="flex gap-2">
              <Input id="sso-redirect" dir="ltr" readOnly value={settings.redirectUri} className="font-mono text-xs" aria-describedby="sso-redirect-hint" />
              <Button type="button" variant="secondary" aria-label={t("oidc.copyRedirect")} onClick={() => copy(settings.redirectUri, tc("toast.copied"))}>
                <Copy className="h-4 w-4" aria-hidden />
              </Button>
            </div>
            <p id="sso-redirect-hint" className="mt-1 text-xs text-muted">{t("oidc.redirectUriHint")}</p>
          </div>

          <div>
            <Label htmlFor="sso-issuer">{t("oidc.issuer")}</Label>
            <div className="flex gap-2">
              <Input id="sso-issuer" type="url" dir="ltr" required maxLength={500} placeholder="https://login.microsoftonline.com/<tenant-id>/v2.0"
                value={issuer} onChange={(e) => setIssuer(e.target.value)} aria-describedby="sso-issuer-hint" />
              <Button type="button" variant="secondary" loading={test.isPending} disabled={!issuer.trim() && !settings.configured} onClick={() => test.mutate()}>
                <PlugZap className="h-4 w-4" aria-hidden /> {t("oidc.test")}
              </Button>
            </div>
            <p id="sso-issuer-hint" className="mt-1 text-xs text-muted">{t("oidc.issuerHint")}</p>
            {testResult && <TestResult result={testResult} />}
          </div>

          <div className="grid gap-4 md:grid-cols-2">
            <div>
              <Label htmlFor="sso-client-id">{t("oidc.clientId")}</Label>
              <Input id="sso-client-id" dir="ltr" required maxLength={255} autoComplete="off" value={clientId} onChange={(e) => setClientId(e.target.value)} />
            </div>
            <div>
              <div className="flex items-baseline justify-between gap-2">
                <Label htmlFor="sso-client-secret">{t("oidc.clientSecret")}</Label>
                {settings.hasClientSecret && <Badge tone="green" className="mb-1.5"><ShieldCheck className="h-3 w-3" aria-hidden /> {t("oidc.secretSaved")}</Badge>}
              </div>
              <Input id="sso-client-secret" type="password" dir="ltr" maxLength={2000} autoComplete="new-password"
                required={!settings.hasClientSecret} placeholder={settings.hasClientSecret ? t("oidc.secretKeepPlaceholder") : undefined}
                value={clientSecret} onChange={(e) => setClientSecret(e.target.value)} aria-describedby="sso-secret-hint" />
              <p id="sso-secret-hint" className="mt-1 text-xs text-muted">{t("oidc.secretHint")}</p>
            </div>
          </div>

          <DomainInput domains={domains} onChange={setDomains} />

          <div>
            <Label htmlFor="sso-default-role">{t("oidc.defaultRole")}</Label>
            <Select id="sso-default-role" value={defaultRole} onChange={(e) => setDefaultRole(e.target.value as SsoRole)} aria-describedby="sso-role-hint">
              {ROLES.map((r) => <option key={r} value={r}>{roleLabel("role", r)}</option>)}
            </Select>
            <p id="sso-role-hint" className="mt-1 text-xs text-muted">{t("oidc.defaultRoleHint")}</p>
          </div>

          <fieldset className="space-y-3">
            <legend className="sr-only">{t("oidc.options")}</legend>
            <Toggle id="sso-active" checked={active} onChange={(v) => { setActive(v); if (!v) setEnforced(false); }}
              label={t("oidc.active")} hint={t("oidc.activeHint")} />
            <Toggle id="sso-jit" checked={jit} onChange={setJit} label={t("oidc.jit")} hint={t("oidc.jitHint")} />
            <Toggle id="sso-enforced" checked={enforced} disabled={!active} onChange={setEnforced} label={t("oidc.enforce")} hint={t("oidc.enforceHint")} />
            {enforced && (
              <p role="note" className="flex gap-2 rounded-lg border border-warning/30 bg-warning/10 px-3 py-2 text-xs text-warning">
                <AlertTriangle className="mt-0.5 h-3.5 w-3.5 shrink-0" aria-hidden /> {t("oidc.enforceWarning")}
              </p>
            )}
          </fieldset>

          <ErrorNote message={error} />
          <div className="flex items-center justify-between gap-3">
            <p className="text-xs text-muted">{settings.updatedAt ? t("oidc.updatedAt", { time: formatDateTime(settings.updatedAt) }) : ""}</p>
            <Button type="submit" loading={save.isPending}>{tc("actions.save")}</Button>
          </div>
        </form>
      </CardBody>
    </Card>
  );
}

function TestResult({ result }: { result: SsoConnectionTest }) {
  const t = useTranslations("sso.oidc.testResult");
  if (!result.ok) {
    return (
      <div role="status" className="mt-2 rounded-lg border border-danger/30 bg-danger/10 px-3 py-2 text-xs text-danger">
        <p className="font-medium">{t("failed")}</p>
        {result.error && <p dir="ltr" className="mt-1 break-all">{result.error}</p>}
      </div>
    );
  }
  const rows: [string, string | null][] = [
    [t("issuer"), result.issuer], [t("authorizationEndpoint"), result.authorizationEndpoint],
    [t("tokenEndpoint"), result.tokenEndpoint], [t("jwksUri"), result.jwksUri],
  ];
  return (
    <div role="status" className="mt-2 rounded-lg border border-jade-500/30 bg-jade-500/10 px-3 py-2 text-xs">
      <p className="font-medium text-jade-400">{t("ok")}</p>
      <dl className="mt-1 grid gap-x-3 gap-y-1 sm:grid-cols-[auto_1fr]">
        {rows.map(([label, value]) => (
          <div key={label} className="contents">
            <dt className="text-muted">{label}</dt>
            <dd dir="ltr" className="break-all font-mono text-start">{value ?? "—"}</dd>
          </div>
        ))}
      </dl>
    </div>
  );
}

function DomainInput({ domains, onChange }: { domains: string[]; onChange: (d: string[]) => void }) {
  const t = useTranslations("sso.oidc");
  const [draft, setDraft] = useState("");
  const [invalid, setInvalid] = useState<string | null>(null);

  const add = () => {
    const values = draft.split(/[\s,;]+/).map((d) => d.trim().toLowerCase().replace(/^@/, "")).filter(Boolean);
    if (values.length === 0) return;
    const bad = values.find((d) => !DOMAIN.test(d));
    if (bad) {
      setInvalid(t("domainInvalid", { domain: bad }));
      return;
    }
    const merged = [...domains];
    for (const v of values) if (!merged.includes(v)) merged.push(v);
    if (merged.length > 20) {
      setInvalid(t("domainsTooMany"));
      return;
    }
    onChange(merged);
    setDraft("");
    setInvalid(null);
  };

  return (
    <div>
      <Label htmlFor="sso-domain">{t("domains")}</Label>
      {domains.length > 0 && (
        <ul className="mb-2 flex flex-wrap gap-1.5" aria-label={t("domains")}>
          {domains.map((d) => (
            <li key={d} className="inline-flex items-center gap-1 rounded-full border border-border bg-surface-2 py-0.5 pe-1 ps-2.5 text-xs" dir="ltr">
              {d}
              <button type="button" className="cursor-pointer rounded-full p-0.5 text-muted hover:text-foreground"
                aria-label={t("removeDomain", { domain: d })} onClick={() => onChange(domains.filter((x) => x !== d))}>
                <X className="h-3 w-3" aria-hidden />
              </button>
            </li>
          ))}
        </ul>
      )}
      <div className="flex gap-2">
        <Input id="sso-domain" dir="ltr" placeholder="example.com" value={draft} autoComplete="off"
          onChange={(e) => { setDraft(e.target.value); setInvalid(null); }}
          onKeyDown={(e) => { if (e.key === "Enter" || e.key === ",") { e.preventDefault(); add(); } }}
          onBlur={() => { if (draft.trim()) add(); }}
          aria-describedby="sso-domain-hint" aria-invalid={invalid ? true : undefined} />
        <Button type="button" variant="secondary" onClick={add} disabled={!draft.trim()}>{t("addDomain")}</Button>
      </div>
      <p id="sso-domain-hint" className="mt-1 text-xs text-muted">{t("domainsHint")}</p>
      {invalid && <p role="alert" className="mt-1 text-xs text-danger">{invalid}</p>}
    </div>
  );
}

function Toggle({ id, checked, onChange, label, hint, disabled }: {
  id: string; checked: boolean; onChange: (v: boolean) => void; label: string; hint?: string; disabled?: boolean;
}) {
  return (
    <div className="flex items-start gap-3">
      <input id={id} type="checkbox" className="mt-1 h-4 w-4 accent-jade-600" checked={checked} disabled={disabled}
        onChange={(e) => onChange(e.target.checked)} aria-describedby={hint ? `${id}-hint` : undefined} />
      <div>
        <label htmlFor={id} className="text-sm font-medium">{label}</label>
        {hint && <p id={`${id}-hint`} className="text-xs text-muted">{hint}</p>}
      </div>
    </div>
  );
}

// ------------------------------------------------------------------ SCIM

const noSubscribe = () => () => {};

function ScimCard({ settings }: { settings: SsoSettings }) {
  // The console forwards /scim/v2 to the API, so the IdP uses this console's own origin.
  const origin = useSyncExternalStore(noSubscribe, () => window.location.origin, () => "");
  const t = useTranslations("sso.scim");
  const tc = useTranslations("common");
  const queryClient = useQueryClient();
  const [issued, setIssued] = useState<IssuedScimToken | null>(null);
  const scim = settings.scim;
  const refresh = () => queryClient.invalidateQueries({ queryKey: ["sso", "settings"] });

  const issue = useMutation({
    mutationFn: ssoAdminApi.issueScimToken,
    onSuccess: (token) => { setIssued(token); void refresh(); },
    onError: (e) => notify.error(e),
  });
  const revoke = useMutation({
    mutationFn: ssoAdminApi.revokeScimToken,
    onSuccess: () => { notify.success(t("revoked")); void refresh(); },
    onError: (e) => notify.error(e),
  });

  const generate = async () => {
    const ok = await confirmAction(scim.tokenActive
      ? { title: t("replaceConfirm.title"), description: t("replaceConfirm.body"), confirmLabel: t("replaceConfirm.action"), tone: "danger" }
      : { title: t("generateConfirm.title"), description: t("generateConfirm.body"), confirmLabel: t("generateConfirm.action") });
    if (ok) issue.mutate();
  };

  const revokeToken = async () => {
    const ok = await confirmAction({ title: t("revokeConfirm.title"), description: t("revokeConfirm.body"), confirmLabel: t("revokeConfirm.action"), tone: "danger" });
    if (ok) revoke.mutate();
  };

  return (
    <Card>
      <CardHeader icon={<Users className="h-4 w-4" aria-hidden />} title={t("title")} subtitle={t("subtitle")}
        actions={<Badge tone={scim.tokenActive ? "green" : "gray"} dot>{scim.tokenActive ? t("active") : t("inactive")}</Badge>} />
      <CardBody className="space-y-4">
        <dl className="grid gap-3 text-sm sm:grid-cols-2">
          <div>
            <dt className="text-xs text-muted">{t("created")}</dt>
            <dd className="ltr-nums">{scim.tokenCreatedAt ? formatDateTime(scim.tokenCreatedAt) : "—"}</dd>
          </div>
          <div>
            <dt className="text-xs text-muted">{t("lastUsed")}</dt>
            <dd className="ltr-nums">{scim.tokenLastUsedAt ? formatDateTime(scim.tokenLastUsedAt) : scim.tokenActive ? t("neverUsed") : "—"}</dd>
          </div>
        </dl>
        <div>
          <p className="text-xs text-muted">{t("baseUrl")}</p>
          <code dir="ltr" className="mt-1 block rounded-lg border border-border bg-surface-2 px-3 py-2 font-mono text-xs">{`${origin}/scim/v2`}</code>
          <p className="mt-1 text-xs text-muted">{t("baseUrlHint")}</p>
        </div>
        <div className="flex flex-wrap gap-2">
          <Button onClick={generate} loading={issue.isPending}><KeyRound className="h-4 w-4" aria-hidden /> {scim.tokenActive ? t("regenerate") : t("generate")}</Button>
          {scim.tokenActive && <Button variant="danger" onClick={revokeToken} loading={revoke.isPending}>{t("revoke")}</Button>}
        </div>
      </CardBody>

      <Dialog open={issued !== null} onOpenChange={(open) => { if (!open) setIssued(null); }}>
        {issued && (
          <DialogContent title={t("tokenDialog.title")} description={t("tokenDialog.description")}>
            <div className="space-y-4">
              <p role="note" className="flex gap-2 rounded-lg border border-warning/30 bg-warning/10 px-3 py-2 text-xs text-warning">
                <AlertTriangle className="mt-0.5 h-3.5 w-3.5 shrink-0" aria-hidden /> {t("tokenDialog.warning")}
              </p>
              <Label htmlFor="scim-token">{t("tokenDialog.token")}</Label>
              <Input id="scim-token" dir="ltr" readOnly value={issued.token} className="font-mono text-xs" onFocus={(e) => e.currentTarget.select()} />
              <div className="flex justify-end gap-2">
                <Button variant="secondary" onClick={() => copy(issued.token, tc("toast.copied"))}><Copy className="h-4 w-4" aria-hidden /> {t("tokenDialog.copy")}</Button>
                <Button onClick={() => setIssued(null)}>{t("tokenDialog.done")}</Button>
              </div>
            </div>
          </DialogContent>
        )}
      </Dialog>
    </Card>
  );
}

// ------------------------------------------------------------------ Help

function SetupHelp() {
  const t = useTranslations("sso.help");
  const providers = [
    { key: "entra", steps: ["step1", "step2", "step3", "step4", "step5"] },
    { key: "okta", steps: ["step1", "step2", "step3", "step4", "step5"] },
  ] as const;
  return (
    <Card className="h-fit">
      <CardHeader title={t("title")} subtitle={t("subtitle")} />
      <CardBody className="space-y-5 text-sm">
        {providers.map((p) => (
          <section key={p.key} aria-labelledby={`help-${p.key}`}>
            <h3 id={`help-${p.key}`} className="mb-2 font-display font-semibold">{t(`${p.key}.title`)}</h3>
            <ol className="list-decimal space-y-1.5 ps-5 text-xs text-muted">
              {p.steps.map((s) => <li key={s}>{t(`${p.key}.${s}`)}</li>)}
            </ol>
          </section>
        ))}
        <p className="rounded-lg border border-border bg-surface-2 px-3 py-2 text-xs text-muted">{t("emailClaim")}</p>
      </CardBody>
    </Card>
  );
}

/** SAML 2.0 alternative to OIDC: IdP entity ID, SSO URL and signing certificate(s); metadata XML can be imported. */
function SamlCard({ settings }: { settings: SsoSettings }) {
  const t = useTranslations("sso.saml");
  const tc = useTranslations("common");
  const qc = useQueryClient();
  const saml = settings.saml;
  const [entityId, setEntityId] = useState(saml?.idpEntityId ?? "");
  const [ssoUrl, setSsoUrl] = useState(saml?.ssoUrl ?? "");
  const [certs, setCerts] = useState((saml?.certificates ?? []).map((c) => c.pem).join("\n"));
  const [domains, setDomains] = useState<string[]>(settings.emailDomains);
  const [metadata, setMetadata] = useState("");
  const importMeta = useMutation({
    mutationFn: () => ssoAdminApi.importSamlMetadata(metadata),
    onSuccess: (m) => { setEntityId(m.idpEntityId); setSsoUrl(m.ssoUrl); setCerts(m.certificates.map((c) => c.pem).join("\n")); notify.success(t("imported")); },
    onError: (e) => notify.error(e),
  });
  const save = useMutation({
    mutationFn: () => ssoAdminApi.update({
      protocol: "SAML", samlIdpEntityId: entityId.trim(), samlSsoUrl: ssoUrl.trim(),
      samlCertificates: certs.split(/(?=-----BEGIN CERTIFICATE-----)/).map((c) => c.trim()).filter(Boolean),
      emailDomains: domains, enforced: settings.enforced, jitProvisioning: settings.jitProvisioning,
      defaultRole: settings.defaultRole === "ADMIN" ? "ANALYST" : settings.defaultRole, active: true,
    }),
    onSuccess: () => { notify.success(t("saved")); qc.invalidateQueries({ queryKey: ["sso"] }); },
    onError: (e) => notify.error(e),
  });
  const sp: [string, string | undefined][] = [[t("spEntityId"), saml?.spEntityId], [t("acsUrl"), saml?.acsUrl], [t("metadataUrl"), saml?.metadataUrl]];
  return (
    <Card>
      <CardHeader icon={<ShieldCheck className="h-4 w-4" aria-hidden />} title={t("title")} subtitle={t("subtitle")}
        actions={settings.protocol === "SAML" ? <Badge tone="green" dot>{t("inUse")}</Badge> : undefined} />
      <CardBody>
        <form className="space-y-4" onSubmit={(e) => { e.preventDefault(); save.mutate(); }}>
          {sp.map(([label, value], i) => (
            <div key={label}>
              <Label htmlFor={`saml-sp-${i}`}>{label}</Label>
              <div className="flex gap-2">
                <Input id={`saml-sp-${i}`} dir="ltr" readOnly value={value ?? ""} className="font-mono text-xs" />
                <Button type="button" variant="secondary" aria-label={label} onClick={() => copy(value ?? "", tc("toast.copied"))}><Copy className="h-4 w-4" aria-hidden /></Button>
              </div>
            </div>
          ))}
          <div>
            <Label htmlFor="saml-meta">{t("metadata")}</Label>
            <textarea id="saml-meta" dir="ltr" rows={3} className="w-full rounded-lg border border-border bg-surface-2 p-2 font-mono text-xs" value={metadata} onChange={(e) => setMetadata(e.target.value)} placeholder="<EntityDescriptor …>" />
            <Button type="button" size="sm" variant="secondary" className="mt-2" disabled={!metadata.trim()} loading={importMeta.isPending} onClick={() => importMeta.mutate()}>{t("import")}</Button>
          </div>
          <div><Label htmlFor="saml-entity">{t("idpEntityId")}</Label><Input id="saml-entity" dir="ltr" required maxLength={500} value={entityId} onChange={(e) => setEntityId(e.target.value)} /></div>
          <div><Label htmlFor="saml-url">{t("ssoUrl")}</Label><Input id="saml-url" type="url" dir="ltr" required maxLength={500} value={ssoUrl} onChange={(e) => setSsoUrl(e.target.value)} /></div>
          <div>
            <Label htmlFor="saml-cert">{t("certificates")}</Label>
            <textarea id="saml-cert" dir="ltr" rows={5} required className="w-full rounded-lg border border-border bg-surface-2 p-2 font-mono text-xs" value={certs} onChange={(e) => setCerts(e.target.value)} placeholder="-----BEGIN CERTIFICATE-----" />
            {saml?.certificates?.map((c) => <p key={c.sha256Fingerprint} className="text-xs text-muted">{c.subject} · {formatDateTime(c.notAfter)}</p>)}
          </div>
          <div><Label>{t("domains")}</Label><DomainInput domains={domains} onChange={setDomains} /></div>
          <div className="flex justify-end"><Button type="submit" loading={save.isPending} disabled={!domains.length}>{t("save")}</Button></div>
        </form>
      </CardBody>
    </Card>
  );
}
