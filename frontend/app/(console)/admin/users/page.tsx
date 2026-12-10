"use client";

import { useState } from "react";
import Link from "next/link";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import * as Dropdown from "@radix-ui/react-dropdown-menu";
import { useTranslations } from "next-intl";
import {
  AlertTriangle, Check, ChevronLeft, ChevronRight, Copy, KeyRound, Lock, LockOpen, Mail, MailX, MoreHorizontal, Send,
  ShieldCheck, ShieldOff, Sparkles, UserCheck, UserPlus, Users, UserX,
} from "lucide-react";
import {
  Badge, Button, Card, CardBody, CardHeader, Empty, ErrorNote, Input, Label, PageHeader, Segmented, Select, Skeleton,
  type Tone,
} from "@/components/ui/primitives";
import { Dialog, DialogClose, DialogContent } from "@/components/ui/dialog";
import { useEnumLabel } from "@/components/ui/enum-label";
import { confirmAction } from "@/components/ui/confirm";
import { SortHeader, useSort } from "@/components/ui/sort";
import { notify } from "@/lib/toast";
import { usersApi } from "@/lib/api/endpoints";
import { ApiRequestError, errorMessage } from "@/lib/api/client";
import { usePermission, useSession } from "@/lib/auth/session";
import { cn, formatDateTime, formatNumber, timeAgo } from "@/lib/utils";
import type { CreatedUser, Permission, Role, User, UserStatus } from "@/types/api";

const ROLES: Role[] = ["ADMIN", "OPERATIONS_MANAGER", "ANALYST", "SUPPORT", "AUDITOR"];

/** Mirrors the backend Role catalogue (com.payops.identity.domain.Role). */
const ROLE_PERMISSIONS: Record<Role, Permission[]> = {
  ADMIN: [
    "PAYMENT_READ", "PAYMENT_WRITE", "PROVIDER_READ", "PROVIDER_MANAGE", "ALERT_READ", "ALERT_MANAGE", "INCIDENT_READ",
    "INCIDENT_MANAGE", "ANALYTICS_READ", "AI_USE", "USER_MANAGE", "AUDIT_READ",
  ],
  OPERATIONS_MANAGER: [
    "PAYMENT_READ", "PAYMENT_WRITE", "PROVIDER_READ", "PROVIDER_MANAGE", "ALERT_READ", "ALERT_MANAGE", "INCIDENT_READ",
    "INCIDENT_MANAGE", "ANALYTICS_READ", "AI_USE", "AUDIT_READ",
  ],
  ANALYST: ["PAYMENT_READ", "PROVIDER_READ", "ALERT_READ", "INCIDENT_READ", "ANALYTICS_READ", "AI_USE"],
  SUPPORT: ["PAYMENT_READ", "PROVIDER_READ", "ALERT_READ", "ALERT_MANAGE", "INCIDENT_READ", "AI_USE"],
  AUDITOR: ["PAYMENT_READ", "PROVIDER_READ", "ALERT_READ", "INCIDENT_READ", "ANALYTICS_READ", "AUDIT_READ"],
};
const ALL_PERMISSIONS = ROLE_PERMISSIONS.ADMIN;

const PAGE_SIZE = 25;
type UserActionKind = "disable" | "enable" | "unlock" | "reset-mfa" | "reset-password" | "resend-invite" | "revoke-invite";

const STATUS_TONE: Record<UserStatus, Tone> = { ACTIVE: "green", DISABLED: "gray", INVITED: "brass", PENDING_VERIFICATION: "amber" };
interface Credentials { title: string; created: CreatedUser }

/** Translation keys and tone of each row action (confirm title/body + result toast). */
const ACTION_COPY: Record<UserActionKind, { title: string; body: string; toast: string; danger: boolean }> = {
  "resend-invite": { title: "resendInviteTitle", body: "resendInviteBody", toast: "inviteResent", danger: false },
  "revoke-invite": { title: "revokeInviteTitle", body: "revokeInviteBody", toast: "inviteRevoked", danger: true },
  unlock: { title: "unlockTitle", body: "unlockBody", toast: "unlocked", danger: false },
  "reset-password": { title: "resetPasswordTitle", body: "resetPasswordBody", toast: "passwordReset", danger: true },
  "reset-mfa": { title: "resetMfaTitle", body: "resetMfaBody", toast: "mfaReset", danger: true },
  disable: { title: "disableTitle", body: "disableBody", toast: "disabled", danger: true },
  enable: { title: "enableTitle", body: "enableBody", toast: "enabled", danger: false },
};

const isPlanLimit = (e: unknown) => e instanceof ApiRequestError && e.error.code === "PLAN_LIMIT_EXCEEDED";

/** Wraps a Latin value (e-mail) in Unicode isolates so it keeps its order inside Arabic text. */
const iso = (v: string) => `${String.fromCharCode(0x2068)}${v}${String.fromCharCode(0x2069)}`;

function initials(name: string) {
  return name.split(" ").map((p) => p[0]).slice(0, 2).join("");
}

// ------------------------------------------------------------------ dialogs
function CredentialsDialog({ value, onClose }: { value: Credentials | null; onClose: () => void }) {
  const t = useTranslations("admin.users.credentials");
  const [copied, setCopied] = useState(false);
  const copy = async () => {
    if (!value) return;
    try {
      await navigator.clipboard.writeText(value.created.temporaryPassword);
      setCopied(true);
      notify.success(t("copied"));
      setTimeout(() => setCopied(false), 1800);
    } catch {
      setCopied(false);
    }
  };
  return (
    <Dialog open={!!value} onOpenChange={(o) => { if (!o) { setCopied(false); onClose(); } }}>
      {value && (
        <DialogContent title={value.title} description={t("description", { name: iso(value.created.user.fullName), email: iso(value.created.user.email) })}>
          <div className="space-y-4">
            <div className="flex items-start gap-2 rounded-lg border border-warning/30 bg-warning/10 px-3 py-2 text-sm text-warning">
              <AlertTriangle className="mt-0.5 h-4 w-4 shrink-0" aria-hidden />
              <span>{t("warning")}</span>
            </div>
            <div>
              <Label htmlFor="temp-password">{t("temporaryPassword")}</Label>
              <div className="flex items-center gap-2">
                <code id="temp-password" dir="ltr" className="flex-1 break-all rounded-lg border border-border bg-surface-2 px-3 py-2 text-start font-mono text-sm">{value.created.temporaryPassword}</code>
                <Button variant="secondary" size="icon" onClick={copy} aria-label={t("copy")}>
                  {copied ? <Check className="h-4 w-4 text-jade-400" aria-hidden /> : <Copy className="h-4 w-4" aria-hidden />}
                </Button>
              </div>
            </div>
            <div className="flex justify-end">
              <DialogClose asChild><Button>{t("done")}</Button></DialogClose>
            </div>
          </div>
        </DialogContent>
      )}
    </Dialog>
  );
}

type InviteMode = "email" | "password";

function InviteDialog({ open, onOpenChange, onCreated, onInvited }: {
  open: boolean; onOpenChange: (o: boolean) => void; onCreated: (c: CreatedUser) => void; onInvited: (u: User) => void;
}) {
  const t = useTranslations("admin.users");
  const label = useEnumLabel();
  const [mode, setMode] = useState<InviteMode>("email");
  const [email, setEmail] = useState("");
  const [fullName, setFullName] = useState("");
  const [role, setRole] = useState<Role>("ANALYST");
  const reset = () => {
    setEmail("");
    setFullName("");
    setRole("ANALYST");
  };
  const create = useMutation({
    mutationFn: async (): Promise<{ created?: CreatedUser; invited?: User }> =>
      mode === "email"
        ? { invited: await usersApi.invite(email.trim(), fullName.trim(), role) }
        : { created: await usersApi.create(email.trim(), fullName.trim(), role) },
    onSuccess: ({ created, invited }) => {
      reset();
      if (created) onCreated(created);
      if (invited) onInvited(invited);
    },
  });
  return (
    <Dialog open={open} onOpenChange={(o) => { if (!o) create.reset(); onOpenChange(o); }}>
      <DialogContent
        title={t("inviteDialog.title")}
        description={mode === "email" ? t("inviteDialog.descriptionEmail") : t("inviteDialog.descriptionPassword")}
      >
        <form
          className="space-y-4"
          onSubmit={(e) => {
            e.preventDefault();
            create.mutate();
          }}
        >
          <Segmented<InviteMode>
            value={mode}
            onChange={(m) => { setMode(m); create.reset(); }}
            options={[{ value: "email", label: t("inviteDialog.modeEmail") }, { value: "password", label: t("inviteDialog.modePassword") }]}
          />
          <div>
            <Label htmlFor="invite-email">{t("inviteDialog.email")}</Label>
            <Input id="invite-email" type="email" dir="ltr" required autoComplete="off" value={email} onChange={(e) => setEmail(e.target.value)} placeholder={t("inviteDialog.emailPlaceholder")} />
          </div>
          <div>
            <Label htmlFor="invite-name">{t("inviteDialog.fullName")}</Label>
            <Input id="invite-name" dir="auto" required value={fullName} onChange={(e) => setFullName(e.target.value)} maxLength={120} />
          </div>
          <div>
            <Label htmlFor="invite-role">{t("inviteDialog.role")}</Label>
            <Select id="invite-role" className="w-full" value={role} onChange={(e) => setRole(e.target.value as Role)} aria-describedby="invite-role-hint">
              {ROLES.map((r) => <option key={r} value={r}>{label("role", r)}</option>)}
            </Select>
            <p id="invite-role-hint" className="mt-1.5 text-xs text-muted">
              {t("inviteDialog.permissionsHint", { count: formatNumber(ROLE_PERMISSIONS[role].length), total: formatNumber(ALL_PERMISSIONS.length) })}
            </p>
          </div>
          <ErrorNote message={create.isError ? errorMessage(create.error) : null} />
          {create.isError && isPlanLimit(create.error) && (
            <div className="flex flex-wrap items-center justify-between gap-2 rounded-lg border border-brass-500/30 bg-brass-500/10 px-3 py-2 text-sm">
              <span>{t("inviteDialog.seatLimit")}</span>
              <Button asChild size="sm" variant="outline">
                <Link href="/settings/billing"><Sparkles className="h-3.5 w-3.5" aria-hidden /> {t("upgradePlan")}</Link>
              </Button>
            </div>
          )}
          <div className="flex justify-end gap-2">
            <DialogClose asChild><Button type="button" variant="ghost">{t("inviteDialog.cancel")}</Button></DialogClose>
            <Button type="submit" loading={create.isPending} disabled={!email.trim() || !fullName.trim()}>
              {mode === "email"
                ? <><Mail className="h-4 w-4" aria-hidden /> {t("inviteDialog.send")}</>
                : <><UserPlus className="h-4 w-4" aria-hidden /> {t("inviteDialog.create")}</>}
            </Button>
          </div>
        </form>
      </DialogContent>
    </Dialog>
  );
}

// ------------------------------------------------------------------ table pieces
function RowActions({ user, self, onAction }: { user: User; self: boolean; onAction: (user: User, action: UserActionKind) => void }) {
  const t = useTranslations("admin.users.menu");
  const item = "flex cursor-pointer items-center gap-2 rounded-lg px-2 py-2 text-sm outline-none data-[highlighted]:bg-surface-2 data-[disabled]:pointer-events-none data-[disabled]:opacity-40";
  const content = "z-50 w-56 rounded-xl border border-border bg-[var(--bg)] p-1.5 shadow-2xl";
  if (user.status === "INVITED") {
    return (
      <Dropdown.Root>
        <Dropdown.Trigger asChild>
          <Button variant="ghost" size="icon" aria-label={t("invitationActions", { name: user.fullName })}><MoreHorizontal className="h-4 w-4" aria-hidden /></Button>
        </Dropdown.Trigger>
        <Dropdown.Portal>
          <Dropdown.Content align="end" sideOffset={6} className={content}>
            <Dropdown.Item className={item} onSelect={() => onAction(user, "resend-invite")}>
              <Send className="h-4 w-4 rtl:-scale-x-100" aria-hidden /> {t("resendInvite")}
            </Dropdown.Item>
            <Dropdown.Item className={cn(item, "text-danger")} onSelect={() => onAction(user, "revoke-invite")}>
              <MailX className="h-4 w-4" aria-hidden /> {t("revokeInvite")}
            </Dropdown.Item>
          </Dropdown.Content>
        </Dropdown.Portal>
      </Dropdown.Root>
    );
  }
  return (
    <Dropdown.Root>
      <Dropdown.Trigger asChild>
        <Button variant="ghost" size="icon" aria-label={t("userActions", { name: user.fullName })}><MoreHorizontal className="h-4 w-4" aria-hidden /></Button>
      </Dropdown.Trigger>
      <Dropdown.Portal>
        <Dropdown.Content align="end" sideOffset={6} className={content}>
          {user.locked && (
            <Dropdown.Item className={item} onSelect={() => onAction(user, "unlock")}>
              <LockOpen className="h-4 w-4" aria-hidden /> {t("unlock")}
            </Dropdown.Item>
          )}
          <Dropdown.Item className={item} onSelect={() => onAction(user, "reset-password")}>
            <KeyRound className="h-4 w-4" aria-hidden /> {t("resetPassword")}
          </Dropdown.Item>
          <Dropdown.Item disabled={!user.mfaEnabled} className={item} onSelect={() => onAction(user, "reset-mfa")}>
            <ShieldOff className="h-4 w-4" aria-hidden /> {t("resetMfa")}
          </Dropdown.Item>
          <Dropdown.Separator className="my-1 h-px bg-border" />
          {user.status === "ACTIVE" ? (
            <Dropdown.Item disabled={self} className={cn(item, "text-danger")} onSelect={() => onAction(user, "disable")}>
              <UserX className="h-4 w-4" aria-hidden /> {t("disable")}
            </Dropdown.Item>
          ) : (
            <Dropdown.Item className={item} onSelect={() => onAction(user, "enable")}>
              <UserCheck className="h-4 w-4" aria-hidden /> {t("enable")}
            </Dropdown.Item>
          )}
        </Dropdown.Content>
      </Dropdown.Portal>
    </Dropdown.Root>
  );
}

function RoleMatrix() {
  const t = useTranslations("admin.users.matrix");
  const label = useEnumLabel();
  return (
    <Card>
      <CardHeader title={t("title")} subtitle={t("subtitle")} icon={<ShieldCheck className="h-4 w-4" />} />
      <CardBody className="overflow-x-auto">
        <table className="w-full min-w-[560px] text-xs">
          <caption className="sr-only">{t("caption")}</caption>
          <thead>
            <tr className="text-start text-muted">
              <th scope="col" className="py-2 pe-3 text-start font-medium">{t("permission")}</th>
              {ROLES.map((r) => <th key={r} scope="col" className="px-2 py-2 text-center font-medium">{label("role", r)}</th>)}
            </tr>
          </thead>
          <tbody>
            {ALL_PERMISSIONS.map((p) => (
              <tr key={p} className="border-t border-border/60">
                <th scope="row" dir="ltr" className="py-1.5 pe-3 text-start font-mono font-normal text-muted">{p}</th>
                {ROLES.map((r) => {
                  const has = ROLE_PERMISSIONS[r].includes(p);
                  return (
                    <td key={r} className="px-2 py-1.5 text-center">
                      {has
                        ? <><Check className="mx-auto h-3.5 w-3.5 text-jade-400" aria-hidden /><span className="sr-only">{t("granted")}</span></>
                        : <><span className="text-muted/40" aria-hidden>—</span><span className="sr-only">{t("notGranted")}</span></>}
                    </td>
                  );
                })}
              </tr>
            ))}
          </tbody>
        </table>
      </CardBody>
    </Card>
  );
}

// ------------------------------------------------------------------ page
type SortKey = "name" | "email" | "role" | "status" | "lastLogin";

function UsersAdmin() {
  const t = useTranslations("admin");
  const tc = useTranslations("common");
  const label = useEnumLabel();
  const qc = useQueryClient();
  const me = useSession((s) => s.user);
  const [page, setPage] = useState(0);
  const [inviteOpen, setInviteOpen] = useState(false);
  const [credentials, setCredentials] = useState<Credentials | null>(null);

  const users = useQuery({ queryKey: ["users", page], queryFn: () => usersApi.list(page, PAGE_SIZE), placeholderData: (prev) => prev });
  const invalidate = () => qc.invalidateQueries({ queryKey: ["users"] });

  const { rows, sort, toggle } = useSort<User, SortKey>(users.data?.items, {
    name: (u) => u.fullName.toLocaleLowerCase(),
    email: (u) => u.email.toLowerCase(),
    role: (u) => label("role", u.role),
    status: (u) => label("userStatus", u.status),
    lastLogin: (u) => (u.lastLoginAt ? Date.parse(u.lastLoginAt) : null),
  });

  const changeRole = useMutation({
    mutationFn: ({ user, role }: { user: User; role: Role }) => usersApi.changeRole(user.id, role),
    onSuccess: (_r, { user, role }) => {
      notify.success(t("users.toast.roleChanged", { name: user.fullName, role: label("role", role) }));
      void invalidate();
    },
    onError: (e) => notify.error(e),
  });

  const runAction = useMutation({
    mutationFn: async ({ user, action }: { user: User; action: UserActionKind }): Promise<void> => {
      if (action === "reset-password") await usersApi.resetPassword(user.id);
      else if (action === "resend-invite") await usersApi.resendInvitation(user.id);
      else if (action === "revoke-invite") await usersApi.revokeInvitation(user.id);
      else await usersApi.action(user.id, action);
    },
    onSuccess: (_, { user, action }) => {
      notify.success(t(`users.toast.${ACTION_COPY[action].toast}`, { email: iso(user.email) }));
      void invalidate();
    },
    onError: (e) => notify.error(e),
  });

  const requestAction = async (user: User, action: UserActionKind) => {
    const copy = ACTION_COPY[action];
    const ok = await confirmAction({
      title: t(`users.confirm.${copy.title}`),
      description: t(`users.confirm.${copy.body}`, { email: iso(user.email) }),
      confirmLabel: t(`users.confirm.${copy.title}`),
      tone: copy.danger ? "danger" : "default",
    });
    if (ok) runAction.mutate({ user, action });
  };

  const requestRoleChange = async (user: User, role: Role) => {
    if (role === user.role) return;
    const ok = await confirmAction({
      title: t("users.confirm.changeRoleTitle"),
      description: t("users.confirm.changeRoleBody", { name: user.fullName, from: label("role", user.role), to: label("role", role) }),
      confirmLabel: t("users.confirm.changeRoleTitle"),
      tone: "danger",
    });
    if (ok) changeRole.mutate({ user, role });
  };

  const data = users.data;
  const th = "px-3 py-2 text-start font-medium";

  return (
    <>
      <PageHeader
        title={t("users.title")}
        subtitle={t("users.subtitle")}
        actions={<Button onClick={() => setInviteOpen(true)}><UserPlus className="h-4 w-4" aria-hidden /> {t("users.invite")}</Button>}
      />

      <div className="space-y-6">
        <Card>
          <CardHeader
            title={t("users.members")}
            subtitle={data ? t("users.count", { count: data.totalItems }) : tc("states.loading")}
            icon={<Users className="h-4 w-4" />}
          />
          <CardBody className="space-y-3">
            <ErrorNote message={users.isError ? errorMessage(users.error) : null} />
            <div className="overflow-x-auto">
              <table className="w-full min-w-[860px] text-sm">
                <caption className="sr-only">{t("users.table.caption")}</caption>
                <thead>
                  <tr className="border-b border-border text-start text-xs uppercase tracking-wider text-muted">
                    <SortHeader label={t("users.table.name")} column="name" sort={sort} onSort={toggle} className="py-2 pe-3 text-start font-medium" />
                    <SortHeader label={t("users.table.email")} column="email" sort={sort} onSort={toggle} className={th} />
                    <SortHeader label={t("users.table.role")} column="role" sort={sort} onSort={toggle} className={th} />
                    <SortHeader label={t("users.table.status")} column="status" sort={sort} onSort={toggle} className={th} />
                    <th scope="col" className={th}>{t("users.table.mfa")}</th>
                    <SortHeader label={t("users.table.lastLogin")} column="lastLogin" sort={sort} onSort={toggle} className={th} />
                    <th scope="col" className="py-2 ps-3 text-end font-medium"><span className="sr-only">{t("users.table.actions")}</span></th>
                  </tr>
                </thead>
                <tbody>
                  {users.isLoading && Array.from({ length: 5 }).map((_, i) => (
                    <tr key={i} className="border-b border-border/60"><td colSpan={7} className="py-3"><Skeleton className="h-8" /></td></tr>
                  ))}
                  {rows.map((u) => {
                    const self = u.id === me?.id;
                    return (
                      <tr key={u.id} className={cn("border-b border-border/60 hover:bg-surface-2/40", u.status === "DISABLED" && "opacity-60")}>
                        <td className="py-3 pe-3">
                          <div className="flex items-center gap-3">
                            <div aria-hidden className="flex h-8 w-8 shrink-0 items-center justify-center rounded-full bg-gradient-to-br from-ink-500 to-ink-700 text-[11px] font-bold text-white">
                              {initials(u.fullName)}
                            </div>
                            <p className="min-w-0 truncate font-medium">
                              <bdi>{u.fullName}</bdi>{self && <span className="ms-1.5 text-xs text-muted">{t("users.you")}</span>}
                            </p>
                          </div>
                        </td>
                        <td className="max-w-[240px] truncate px-3 py-3 text-xs text-muted"><span dir="ltr">{u.email}</span></td>
                        <td className="px-3 py-3">
                          <Select
                            aria-label={t("users.roleFor", { name: u.fullName })}
                            className="h-8 text-xs"
                            value={u.role}
                            disabled={self || u.status === "DISABLED" || (changeRole.isPending && changeRole.variables?.user.id === u.id)}
                            title={self ? t("users.cannotChangeOwnRole") : undefined}
                            onChange={(e) => void requestRoleChange(u, e.target.value as Role)}
                          >
                            {ROLES.map((r) => <option key={r} value={r}>{label("role", r)}</option>)}
                          </Select>
                        </td>
                        <td className="px-3 py-3">
                          <div className="flex flex-wrap gap-1.5">
                            <Badge tone={STATUS_TONE[u.status]} dot>{label("userStatus", u.status)}</Badge>
                            {u.locked && <Badge tone="red"><Lock className="h-3 w-3" aria-hidden /> {t("users.table.locked")}</Badge>}
                            {u.mustChangePassword && <Badge tone="amber">{t("users.table.pendingPassword")}</Badge>}
                          </div>
                        </td>
                        <td className="px-3 py-3">
                          {u.status === "INVITED"
                            ? <span className="text-xs text-muted"><span aria-hidden>—</span><span className="sr-only">{t("users.table.notApplicable")}</span></span>
                            : u.mfaEnabled
                              ? <Badge tone="jade"><ShieldCheck className="h-3 w-3" aria-hidden /> {t("users.table.mfaOn")}</Badge>
                              : <Badge tone="amber"><ShieldOff className="h-3 w-3" aria-hidden /> {t("users.table.mfaOff")}</Badge>}
                        </td>
                        <td className="px-3 py-3 text-xs text-muted" title={u.lastLoginAt ? formatDateTime(u.lastLoginAt) : undefined}>
                          {u.lastLoginAt ? timeAgo(u.lastLoginAt) : t("users.table.never")}
                        </td>
                        <td className="py-3 ps-3 text-end">
                          <RowActions user={u} self={self} onAction={(user, action) => void requestAction(user, action)} />
                        </td>
                      </tr>
                    );
                  })}
                </tbody>
              </table>
            </div>
            {data && data.items.length === 0 && <Empty icon={<Users className="h-8 w-8" />} title={t("users.empty.title")} hint={t("users.empty.hint")} />}
            {data && data.totalPages > 1 && (
              <div className="flex items-center justify-between pt-2 text-xs text-muted">
                <span>{t("pagination.page", { page: formatNumber(data.page + 1), pages: formatNumber(data.totalPages) })}</span>
                <div className="flex gap-2">
                  <Button variant="secondary" size="sm" disabled={page === 0} onClick={() => setPage((p) => p - 1)} aria-label={t("pagination.previous")}><ChevronLeft className="h-4 w-4 rtl:rotate-180" aria-hidden /></Button>
                  <Button variant="secondary" size="sm" disabled={page + 1 >= data.totalPages} onClick={() => setPage((p) => p + 1)} aria-label={t("pagination.next")}><ChevronRight className="h-4 w-4 rtl:rotate-180" aria-hidden /></Button>
                </div>
              </div>
            )}
          </CardBody>
        </Card>

        <RoleMatrix />
      </div>

      <InviteDialog
        open={inviteOpen}
        onOpenChange={setInviteOpen}
        onCreated={(created) => {
          setInviteOpen(false);
          setCredentials({ title: t("users.credentials.userCreatedTitle"), created });
          notify.success(t("users.toast.created", { email: iso(created.user.email) }));
          void invalidate();
        }}
        onInvited={(invited) => {
          setInviteOpen(false);
          notify.success(t("users.toast.invited", { email: iso(invited.email) }));
          void invalidate();
        }}
      />

      <CredentialsDialog value={credentials} onClose={() => setCredentials(null)} />
    </>
  );
}

export default function UsersPage() {
  const t = useTranslations("admin.restricted");
  const allowed = usePermission("USER_MANAGE");
  if (!allowed) {
    return (
      <Card>
        <Empty icon={<Lock className="h-8 w-8" />} title={t("title")} hint={t("users")} />
      </Card>
    );
  }
  return <UsersAdmin />;
}
