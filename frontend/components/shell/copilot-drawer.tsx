"use client";

import { create } from "zustand";
import { useLocale, useTranslations } from "next-intl";
import { AnimatePresence, motion } from "framer-motion";
import { Bot, Maximize2, X } from "lucide-react";
import Link from "next/link";
import { CopilotChat } from "@/components/ai/copilot-chat";

export const useCopilot = create<{ open: boolean; setOpen: (o: boolean) => void }>((set) => ({
  open: false,
  setOpen: (open) => set({ open }),
}));

export function CopilotDrawer() {
  const { open, setOpen } = useCopilot();
  const t = useTranslations("copilot");
  // Slides in from the inline end: the right in English, the left in Arabic.
  const hidden = useLocale() === "ar" ? "-100%" : "100%";
  return (
    <AnimatePresence>
      {open && (
        <>
          <motion.div className="fixed inset-0 z-40 bg-ink-950/50 backdrop-blur-[2px]" initial={{ opacity: 0 }} animate={{ opacity: 1 }} exit={{ opacity: 0 }} onClick={() => setOpen(false)} aria-hidden />
          <motion.aside
            aria-label={t("drawer.label")}
            className="fixed inset-y-0 end-0 z-50 flex w-full max-w-md flex-col border-s border-jade-500/20 bg-[var(--bg)] shadow-2xl"
            initial={{ x: hidden }} animate={{ x: 0 }} exit={{ x: hidden }} transition={{ type: "spring", damping: 30, stiffness: 300 }}
          >
            <div className="flex items-center justify-between border-b border-border px-4 py-3">
              <div className="flex items-center gap-2 font-display font-semibold"><Bot className="h-5 w-5 text-brass-400" aria-hidden /> {t("chat.heading")}</div>
              <div className="flex gap-1">
                <Link href="/copilot" onClick={() => setOpen(false)} className="rounded-md p-1.5 text-muted hover:text-foreground" aria-label={t("drawer.fullScreen")}>
                  <Maximize2 className="h-4 w-4" aria-hidden />
                </Link>
                <button onClick={() => setOpen(false)} className="rounded-md p-1.5 text-muted hover:text-foreground cursor-pointer" aria-label={t("drawer.close")}><X className="h-4 w-4" aria-hidden /></button>
              </div>
            </div>
            <div className="min-h-0 flex-1"><CopilotChat compact /></div>
          </motion.aside>
        </>
      )}
    </AnimatePresence>
  );
}
