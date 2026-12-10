"use client";

import { useMemo, useState } from "react";
import { useRouter } from "next/navigation";
import { create } from "zustand";
import { useTranslations } from "next-intl";
import * as DialogPrimitive from "@radix-ui/react-dialog";
import { ArrowRight, Bot, CreditCard, Search } from "lucide-react";
import { useCopilot } from "./copilot-drawer";
import { useConversation } from "@/components/ai/copilot-chat";
import { cn } from "@/lib/utils";

export const useCommandPalette = create<{ open: boolean; setOpen: (o: boolean) => void }>((set) => ({
  open: false,
  setOpen: (open) => set({ open }),
}));

/** [message key under dashboard.palette.pages, route]. */
const PAGES = [
  ["dashboard", "/dashboard"], ["payments", "/payments"], ["providers", "/providers"], ["alerts", "/alerts"],
  ["incidents", "/incidents"], ["reconciliation", "/reconciliation"], ["analytics", "/analytics"], ["copilot", "/copilot"], ["users", "/admin/users"],
  ["audit", "/admin/audit"], ["security", "/settings/security"],
] as const;

export function CommandPalette() {
  const { open, setOpen } = useCommandPalette();
  const t = useTranslations("dashboard.palette");
  const router = useRouter();
  const openCopilot = useCopilot((s) => s.setOpen);
  const [query, setQuery] = useState("");
  const [index, setIndex] = useState(0);

  const onOpenChange = (next: boolean) => {
    if (!next) setQuery("");
    setOpen(next);
  };

  const actions = useMemo(() => {
    const q = query.trim();
    const list: { label: string; hint: string; icon: React.ElementType; run: () => void }[] = [];
    if (/^PAY-[A-Z0-9]{12}$/i.test(q)) {
      const reference = q.toUpperCase();
      list.push({ label: t("openPayment", { reference }), hint: t("hints.payment"), icon: CreditCard, run: () => router.push(`/payments/${reference}`) });
    }
    PAGES.map(([key, href]) => [t(`pages.${key}`), href] as const)
      .filter(([label]) => label.toLocaleLowerCase().includes(q.toLocaleLowerCase()))
      .forEach(([label, href]) => list.push({ label, hint: t("hints.goTo"), icon: ArrowRight, run: () => router.push(href) }));
    if (q) {
      list.push({ label: t("searchPayments", { query: q }), hint: t("hints.aiSearch"), icon: Search, run: () => router.push(`/payments?ask=${encodeURIComponent(q)}`) });
      list.push({
        label: t("askCopilot", { query: q }), hint: t("hints.ai"), icon: Bot,
        run: () => {
          openCopilot(true);
          useConversation.getState().setSuggestions([q, ...useConversation.getState().suggestions.filter((s) => s !== q)]);
        },
      });
    }
    return list;
  }, [query, router, openCopilot, t]);

  const run = (i: number) => {
    actions[i]?.run();
    onOpenChange(false);
  };

  return (
    <DialogPrimitive.Root open={open} onOpenChange={onOpenChange}>
      <DialogPrimitive.Portal>
        <DialogPrimitive.Overlay className="fixed inset-0 z-50 bg-ink-950/70 backdrop-blur-sm" />
        <DialogPrimitive.Content className="fixed inset-x-0 top-[15vh] z-50 mx-auto w-[92vw] max-w-xl overflow-hidden rounded-2xl border border-jade-500/25 bg-[var(--bg)] shadow-2xl">
          <DialogPrimitive.Title className="sr-only">{t("title")}</DialogPrimitive.Title>
          <DialogPrimitive.Description className="sr-only">{t("description")}</DialogPrimitive.Description>
          <div className="flex items-center gap-3 border-b border-border px-4">
            <Search className="h-4 w-4 text-jade-400" aria-hidden />
            <input
              autoFocus
              value={query}
              onChange={(e) => { setQuery(e.target.value); setIndex(0); }}
              onKeyDown={(e) => {
                if (e.key === "ArrowDown") { e.preventDefault(); setIndex((i) => Math.min(i + 1, actions.length - 1)); }
                if (e.key === "ArrowUp") { e.preventDefault(); setIndex((i) => Math.max(i - 1, 0)); }
                if (e.key === "Enter") { e.preventDefault(); run(index); }
              }}
              placeholder={t("placeholder")}
              aria-label={t("inputLabel")}
              dir="auto"
              className="h-14 flex-1 bg-transparent text-sm outline-none"
            />
          </div>
          <div className="max-h-80 overflow-y-auto p-2">
            {actions.map((a, i) => {
              const Icon = a.icon;
              return (
                <button key={a.label} onMouseEnter={() => setIndex(i)} onClick={() => run(i)}
                  className={cn("flex w-full items-center gap-3 rounded-lg px-3 py-2.5 text-start text-sm cursor-pointer", i === index ? "bg-jade-500/10 text-jade-400" : "text-foreground")}>
                  <Icon className={cn("h-4 w-4", Icon === ArrowRight && "rtl:rotate-180")} aria-hidden />
                  <span className="flex-1 truncate">{a.label}</span>
                  <span className="text-[10px] uppercase tracking-wider text-muted">{a.hint}</span>
                </button>
              );
            })}
          </div>
        </DialogPrimitive.Content>
      </DialogPrimitive.Portal>
    </DialogPrimitive.Root>
  );
}
