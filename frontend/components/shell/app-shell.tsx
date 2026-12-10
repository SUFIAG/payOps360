"use client";

import Link from "next/link";
import { usePathname, useRouter } from "next/navigation";
import { useEffect, useState } from "react";
import * as Dropdown from "@radix-ui/react-dropdown-menu";
import {
  Activity, AlertTriangle, BarChart3, Bell, BellRing, Bot, CreditCard, FileClock, Gauge, Globe2, Inbox, Languages, LogOut, Moon,
  Receipt, Scale, Search, Server, ShieldCheck, Siren, Sparkles, Sun, Users,
  Undo2, Gavel, ShieldAlert, Plug, KeyRound, Banknote, CalendarClock, ShieldX, FileSearch, Route, BookOpen, UserCheck, Webhook } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { Logo } from "./logo";
import { useTheme } from "./theme";
import { CopilotDrawer, useCopilot } from "./copilot-drawer";
import { CommandPalette, useCommandPalette } from "./command-palette";
import { useSession } from "@/lib/auth/session";
import { refreshSession } from "@/lib/api/client";
import { useQuery } from "@tanstack/react-query";
import { accountApi, authApi, devApi } from "@/lib/api/endpoints";
import { applyProfile, loadFxRates, savePreferences } from "@/lib/locale";
import { useRegion } from "@/lib/region";
import { notify } from "@/lib/toast";
import { useEnumLabel } from "@/components/ui/enum-label";
import { describeNotification, useLive, useLiveStream } from "@/lib/live";
import { cn, timeAgo } from "@/lib/utils";
import type { Permission } from "@/types/api";

/** `label` and `section` are keys in messages/<locale>/shell.json (nav.* and sections.*). */
const NAV: { href: string; label: string; icon: React.ElementType; permission?: Permission; section: string }[] = [
  { href: "/dashboard", label: "commandCenter", icon: Gauge, section: "operate" },
  { href: "/payments", label: "payments", icon: CreditCard, permission: "PAYMENT_READ", section: "operate" },
  { href: "/providers", label: "providers", icon: Server, permission: "PROVIDER_READ", section: "operate" },
  { href: "/alerts", label: "alerts", icon: AlertTriangle, permission: "ALERT_READ", section: "operate" },
  { href: "/incidents", label: "incidents", icon: Siren, permission: "INCIDENT_READ", section: "operate" },
  { href: "/reconciliation", label: "reconciliation", icon: Scale, permission: "RECON_READ", section: "operate" },
  { href: "/refunds", label: "refunds", icon: Undo2, permission: "PAYMENT_READ", section: "operate" },
  { href: "/disputes", label: "disputes", icon: Gavel, permission: "PAYMENT_READ", section: "operate" },
  { href: "/payouts", label: "payouts", icon: Banknote, permission: "PAYMENT_READ", section: "operate" },
  { href: "/schedules", label: "schedules", icon: CalendarClock, permission: "PAYMENT_READ", section: "operate" },
  { href: "/fraud", label: "fraud", icon: ShieldX, permission: "FRAUD_REVIEW", section: "operate" },
  { href: "/ledger", label: "ledger", icon: BookOpen, permission: "LEDGER_READ", section: "operate" },
  { href: "/analytics", label: "analytics", icon: BarChart3, permission: "ANALYTICS_READ", section: "intelligence" },
  { href: "/copilot", label: "copilot", icon: Bot, permission: "AI_USE", section: "intelligence" },
  { href: "/admin/users", label: "users", icon: Users, permission: "USER_MANAGE", section: "govern" },
  { href: "/admin/audit", label: "audit", icon: FileClock, permission: "AUDIT_READ", section: "govern" },
  { href: "/screening", label: "screening", icon: ShieldAlert, permission: "SCREENING_REVIEW", section: "govern" },
  { href: "/kyc", label: "kyc", icon: UserCheck, permission: "KYC_MANAGE", section: "govern" },
  { href: "/aml", label: "aml", icon: FileSearch, permission: "AML_REVIEW", section: "govern" },
  { href: "/settings/routing", label: "routing", icon: Route, permission: "ROUTING_MANAGE", section: "govern" },
  { href: "/settings/operations", label: "operations", icon: Activity, permission: "OPS_MANAGE", section: "govern" },
  { href: "/settings/notifications", label: "notifications", icon: BellRing, permission: "NOTIFICATION_MANAGE", section: "govern" },
  { href: "/settings/billing", label: "billing", icon: Receipt, permission: "BILLING_MANAGE", section: "govern" },
  { href: "/settings/connectors", label: "connectors", icon: Plug, permission: "CONNECTOR_MANAGE", section: "govern" },
  { href: "/settings/sso", label: "sso", icon: KeyRound, permission: "SSO_MANAGE", section: "govern" },
  { href: "/settings/developer", label: "developer", icon: Webhook, permission: "DEVELOPER_MANAGE", section: "govern" },
  { href: "/settings/preferences", label: "preferences", icon: Globe2, section: "govern" },
  { href: "/settings/security", label: "security", icon: ShieldCheck, section: "govern" },
];
const DEV_MAILBOX = { href: "/admin/mailbox", label: "devMailbox", icon: Inbox, permission: "USER_MANAGE" as Permission, section: "govern" };

/** Restores the session from the HttpOnly refresh cookie and loads the profile. */
function useAuthGate() {
  const router = useRouter();
  const pathname = usePathname();
  const { status, user, accessToken } = useSession();

  useEffect(() => {
    let cancelled = false;
    (async () => {
      if (!accessToken && !(await refreshSession())) {
        if (!cancelled) router.replace(`/login?next=${encodeURIComponent(pathname)}`);
        return;
      }
      if (!user) {
        try {
          const me = await accountApi.me();
          if (cancelled) return;
          // Saved language differs from the rendered one: reload in that language first.
          if (me.preferences && applyProfile(me.preferences)) return;
          await loadFxRates();
          if (!cancelled) useSession.getState().setUser(me.user, me.organizationName);
        } catch {
          if (!cancelled) router.replace("/login");
        }
      }
    })();
    return () => {
      cancelled = true;
    };
  }, [accessToken, user, router, pathname]);

  useEffect(() => {
    if (status === "anonymous") router.replace("/login");
  }, [status, router]);

  useEffect(() => {
    if (user?.mustChangePassword && pathname !== "/settings/security") router.replace("/settings/security?required=1");
  }, [user, pathname, router]);

  return !!user && !!accessToken;
}

export function AppShell({ children }: { children: React.ReactNode }) {
  const ready = useAuthGate();
  const t = useTranslations("shell");
  const tDashboard = useTranslations("dashboard");
  const enumLabel = useEnumLabel();
  const locale = useLocale();
  const calendar = useRegion((s) => s.calendar);
  const [switching, setSwitching] = useState(false);
  const switchLanguage = async () => {
    setSwitching(true);
    try {
      await savePreferences(locale === "ar" ? "en" : "ar", calendar);
    } catch (e) {
      setSwitching(false);
      notify.error(e);
    }
  };
  useLiveStream();
  const pathname = usePathname();
  const router = useRouter();
  const { user, organizationName } = useSession();
  const { theme, toggle } = useTheme();
  const openCopilot = useCopilot((s) => s.setOpen);
  const openPalette = useCommandPalette((s) => s.setOpen);
  const { connected, notifications, unread, markRead } = useLive();
  const [signingOut, setSigningOut] = useState(false);
  // The dev mailbox only exists in the backend's dev profile: show it when the endpoint answers, hide on 404.
  const canManageUsers = !!user?.permissions.includes("USER_MANAGE");
  const mailboxProbe = useQuery({
    queryKey: ["dev-mailbox-probe"],
    queryFn: () => devApi.mailbox(1),
    enabled: ready && canManageUsers,
    retry: false,
    staleTime: Infinity,
  });
  const mailboxAvailable = mailboxProbe.isSuccess;

  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      if ((e.metaKey || e.ctrlKey) && e.key.toLowerCase() === "k") {
        e.preventDefault();
        openPalette(true);
      }
      if ((e.metaKey || e.ctrlKey) && e.key.toLowerCase() === "j") {
        e.preventDefault();
        openCopilot(true);
      }
    };
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  }, [openCopilot, openPalette]);

  const signOut = async () => {
    setSigningOut(true);
    try {
      await authApi.logout();
    } finally {
      useSession.getState().expire();
      router.replace("/login");
    }
  };

  if (!ready) {
    return (
      <div className="console-backdrop flex min-h-screen items-center justify-center" role="status" aria-live="polite">
        <span className="sr-only">{t("loading")}</span>
        <div className="flex flex-col items-center gap-4">
          <Logo />
          <div className="h-1 w-40 overflow-hidden rounded-full bg-surface-2">
            <div className="h-full w-1/2 animate-[pulse_1.2s_ease-in-out_infinite] rounded-full bg-jade-500" />
          </div>
        </div>
      </div>
    );
  }

  const items = [...NAV, ...(mailboxAvailable ? [DEV_MAILBOX] : [])]
    .filter((n) => !n.permission || user?.permissions.includes(n.permission));
  const sections = [...new Set(items.map((i) => i.section))];

  return (
    <div className="console-backdrop min-h-screen">
      <a href="#main" className="skip-link">{t("skipToContent")}</a>
      <aside aria-label={t("primaryNavigation")} className="fixed inset-y-0 start-0 z-30 hidden w-64 flex-col border-e border-border bg-[var(--surface)]/60 backdrop-blur-xl lg:flex">
        <div className="px-5 py-5"><Logo /></div>
        <nav className="flex-1 space-y-5 overflow-y-auto px-3 py-2">
          {sections.map((section) => (
            <div key={section}>
              <p className="px-3 pb-1.5 text-[10px] font-semibold uppercase tracking-[0.2em] text-muted/70">{t(`sections.${section}`)}</p>
              {items.filter((i) => i.section === section).map((item) => {
                const active = pathname === item.href || pathname.startsWith(item.href + "/");
                const Icon = item.icon;
                return (
                  <Link
                    key={item.href}
                    href={item.href}
                    aria-current={active ? "page" : undefined}
                    className={cn(
                      "group flex items-center gap-3 rounded-lg px-3 py-2 text-sm transition-all",
                      active ? "bg-surface text-foreground font-medium shadow-[var(--shadow-card)] ring-1 ring-border [&>svg]:text-jade-400" : "text-muted hover:bg-surface-2 hover:text-foreground",
                    )}
                  >
                    <Icon className="h-4 w-4" aria-hidden />
                    {t(`nav.${item.label}`)}
                  </Link>
                );
              })}
            </div>
          ))}
        </nav>
        <div className="m-3 rounded-xl border border-brass-400/25 bg-brass-400/[0.06] p-3">
          <div className="flex items-center gap-2 text-xs font-medium text-brass-400"><Sparkles className="h-3.5 w-3.5" aria-hidden /> {t("copilotCard.title")}</div>
          <p className="mt-1 text-[11px] text-muted">{t("copilotCard.body")} <kbd className="rounded bg-surface-2 px-1">Ctrl J</kbd></p>
          <button onClick={() => openCopilot(true)} className="mt-2 w-full rounded-md bg-ink-950 py-1.5 text-xs font-semibold text-[#eeece7] ring-1 ring-brass-400/40 transition-colors hover:bg-ink-800 dark:bg-brass-400 dark:text-ink-950 dark:ring-0 dark:hover:bg-brass-300 cursor-pointer">
            {t("copilotCard.action")}
          </button>
        </div>
      </aside>

      <div className="lg:ps-64">
        <header className="sticky top-0 z-20 flex h-16 items-center gap-3 border-b border-border bg-[var(--bg)]/70 px-4 backdrop-blur-xl lg:px-8">
          <div className="lg:hidden"><Logo withText={false} /></div>
          <button
            onClick={() => openPalette(true)}
            className="flex h-10 max-w-md flex-1 items-center gap-2 rounded-lg border border-border bg-surface-2 px-3 text-start text-sm text-muted hover:border-jade-500/40 cursor-pointer"
          >
            <Search className="h-4 w-4" aria-hidden />
            <span className="flex-1 truncate">{t("searchPlaceholder")}</span>
            <kbd className="hidden rounded bg-[var(--bg)] px-1.5 py-0.5 text-[10px] sm:block">Ctrl K</kbd>
          </button>
          <div className="ms-auto flex items-center gap-2">
            <span className={cn("hidden items-center gap-1.5 rounded-full border px-2.5 py-1 text-[11px] sm:flex",
              connected ? "border-jade-500/30 text-jade-400" : "border-border text-muted")}>
              <Activity className="h-3 w-3" aria-hidden /> {connected ? t("live") : t("connecting")}
            </span>
            <button onClick={() => openCopilot(true)} className="flex h-9 items-center gap-1.5 rounded-lg border border-brass-400/40 px-3 text-xs font-medium text-brass-400 transition-colors hover:bg-brass-400/10 cursor-pointer">
              <Bot className="h-4 w-4" aria-hidden /> <span className="hidden sm:inline">{t("copilot")}</span>
            </button>
            <Dropdown.Root onOpenChange={(o) => o && markRead()}>
              <Dropdown.Trigger className="relative flex h-9 w-9 items-center justify-center rounded-lg text-muted hover:bg-surface-2 hover:text-foreground cursor-pointer" aria-label={t("notifications.label")}>
                <Bell className="h-4 w-4" />
                {unread > 0 && <span className="absolute end-1 top-1 flex h-4 min-w-4 items-center justify-center rounded-full bg-danger px-1 text-[9px] font-bold text-white">{unread}</span>}
              </Dropdown.Trigger>
              <Dropdown.Portal>
                <Dropdown.Content align="end" sideOffset={8} className="z-50 w-80 rounded-xl border border-border bg-[var(--bg)] p-2 shadow-2xl">
                  <p className="px-2 py-1.5 text-xs font-semibold uppercase tracking-wider text-muted">{t("notifications.title")}</p>
                  {notifications.length === 0 && <p className="px-2 py-4 text-center text-xs text-muted">{t("notifications.empty")}</p>}
                  {notifications.slice(0, 8).map((n) => {
                    const d = describeNotification(n, tDashboard);
                    return (
                      <Dropdown.Item key={n.id} onSelect={() => router.push(d.href)} className="cursor-pointer rounded-lg px-2 py-2 outline-none hover:bg-surface-2">
                        <p className="flex items-center gap-2 text-sm font-medium">
                          <span className={cn("h-2 w-2 rounded-full", d.severity === "CRITICAL" || d.severity === "HIGH" ? "bg-danger" : "bg-warning")} />
                          <span className="truncate">{d.title}</span>
                        </p>
                        <p className="line-clamp-2 ps-4 text-xs text-muted">{d.detail}</p>
                        <p className="ps-4 text-[10px] text-muted/70">{timeAgo(new Date(n.at).toISOString())}</p>
                      </Dropdown.Item>
                    );
                  })}
                </Dropdown.Content>
              </Dropdown.Portal>
            </Dropdown.Root>
            <button
              onClick={switchLanguage}
              disabled={switching}
              lang={locale === "ar" ? "en" : "ar"}
              className="flex h-9 items-center gap-1.5 rounded-lg px-2 text-xs font-medium text-muted hover:bg-surface-2 hover:text-foreground disabled:opacity-50 cursor-pointer"
              aria-label={t("switchLanguage")}
              data-testid="language-switch"
            >
              <Languages className="h-4 w-4" aria-hidden />
              <span>{locale === "ar" ? "English" : "العربية"}</span>
            </button>
            <button onClick={toggle} className="flex h-9 w-9 items-center justify-center rounded-lg text-muted hover:bg-surface-2 hover:text-foreground cursor-pointer" aria-label={t("toggleTheme")}>
              {theme === "dark" ? <Sun className="h-4 w-4" aria-hidden /> : <Moon className="h-4 w-4" aria-hidden />}
            </button>
            <Dropdown.Root>
              <Dropdown.Trigger className="flex items-center gap-2 rounded-lg px-2 py-1 hover:bg-surface-2 cursor-pointer" aria-label={t("account.menu")}>
                <div className="flex h-8 w-8 items-center justify-center rounded-full bg-gradient-to-br from-ink-700 to-ink-950 text-xs font-semibold text-[#e6cc96] ring-1 ring-brass-400/40">
                  {user?.fullName.split(" ").map((p) => p[0]).slice(0, 2).join("")}
                </div>
                <div className="hidden text-start leading-tight md:block">
                  <div className="text-xs font-medium">{user?.fullName}</div>
                  <div className="text-[10px] text-muted">{organizationName}</div>
                </div>
              </Dropdown.Trigger>
              <Dropdown.Portal>
                <Dropdown.Content align="end" sideOffset={8} className="z-50 w-60 rounded-xl border border-border bg-[var(--bg)] p-2 shadow-2xl">
                  <div className="px-2 py-2">
                    <p className="text-sm font-medium">{user?.email}</p>
                    <p className="text-xs text-muted">{enumLabel("role", user?.role)} · {user?.mfaEnabled ? t("account.mfaOn") : t("account.mfaOff")}</p>
                  </div>
                  <Dropdown.Item onSelect={() => router.push("/settings/security")} className="flex cursor-pointer items-center gap-2 rounded-lg px-2 py-2 text-sm outline-none hover:bg-surface-2">
                    <ShieldCheck className="h-4 w-4" aria-hidden /> {t("account.security")}
                  </Dropdown.Item>
                  <Dropdown.Item onSelect={() => router.push("/settings/preferences")} className="flex cursor-pointer items-center gap-2 rounded-lg px-2 py-2 text-sm outline-none hover:bg-surface-2">
                    <Globe2 className="h-4 w-4" aria-hidden /> {t("account.preferences")}
                  </Dropdown.Item>
                  <Dropdown.Item disabled={signingOut} onSelect={signOut} className="flex cursor-pointer items-center gap-2 rounded-lg px-2 py-2 text-sm text-danger outline-none hover:bg-danger/10">
                    <LogOut className="h-4 w-4" aria-hidden /> {t("account.signOut")}
                  </Dropdown.Item>
                </Dropdown.Content>
              </Dropdown.Portal>
            </Dropdown.Root>
          </div>
        </header>
        <nav aria-label={t("primaryNavigation")} className="flex gap-1 overflow-x-auto border-b border-border px-4 py-2 lg:hidden">
          {items.map((item) => (
            <Link key={item.href} href={item.href} className={cn("whitespace-nowrap rounded-md px-3 py-1.5 text-xs",
              pathname.startsWith(item.href) ? "bg-jade-500/15 text-jade-400" : "text-muted")}>{t(`nav.${item.label}`)}</Link>
          ))}
        </nav>
        <main id="main" tabIndex={-1} key={pathname} className="mx-auto max-w-[1600px] animate-rise px-4 py-6 focus:outline-none lg:px-8">{children}</main>
      </div>
      <CopilotDrawer />
      <CommandPalette />
    </div>
  );
}
