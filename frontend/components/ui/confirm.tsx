"use client";

import * as AlertDialog from "@radix-ui/react-alert-dialog";
import { create } from "zustand";
import { useTranslations } from "next-intl";
import { AlertTriangle } from "lucide-react";
import { Button } from "./primitives";

interface ConfirmOptions {
  title: string;
  description?: string;
  confirmLabel?: string;
  cancelLabel?: string;
  /** "danger" for destructive actions (red button). */
  tone?: "danger" | "default";
}

interface ConfirmState {
  open: boolean;
  options: ConfirmOptions | null;
  resolve: ((ok: boolean) => void) | null;
  ask: (options: ConfirmOptions) => Promise<boolean>;
  settle: (ok: boolean) => void;
}

const useConfirmStore = create<ConfirmState>((set, get) => ({
  open: false,
  options: null,
  resolve: null,
  ask: (options) =>
    new Promise<boolean>((resolve) => {
      get().resolve?.(false);
      set({ open: true, options, resolve });
    }),
  settle: (ok) => {
    get().resolve?.(ok);
    set({ open: false, resolve: null });
  },
}));

/**
 * Styled, accessible replacement for window.confirm(). Usage:
 *   if (await confirmAction({ title: t("revokeTitle"), tone: "danger" })) { ... }
 */
export function confirmAction(options: ConfirmOptions): Promise<boolean> {
  return useConfirmStore.getState().ask(options);
}

/** Mounted once in Providers. */
export function ConfirmHost() {
  const t = useTranslations("common.actions");
  const { open, options, settle } = useConfirmStore();
  return (
    <AlertDialog.Root open={open} onOpenChange={(o) => !o && settle(false)}>
      <AlertDialog.Portal>
        <AlertDialog.Overlay className="fixed inset-0 z-[60] bg-black/50 backdrop-blur-sm data-[state=open]:animate-in data-[state=open]:fade-in-0" />
        <AlertDialog.Content className="fixed left-1/2 top-1/2 z-[61] w-[min(92vw,26rem)] -translate-x-1/2 -translate-y-1/2 rounded-2xl border border-border bg-[var(--bg)] p-6 shadow-2xl focus:outline-none">
          <div className="flex gap-3">
            {options?.tone === "danger" && (
              <div className="flex h-9 w-9 shrink-0 items-center justify-center rounded-full bg-danger/10 text-danger">
                <AlertTriangle className="h-4 w-4" aria-hidden />
              </div>
            )}
            <div className="min-w-0">
              <AlertDialog.Title className="font-display text-base font-semibold">{options?.title}</AlertDialog.Title>
              {options?.description && (
                <AlertDialog.Description className="mt-1.5 text-sm text-muted">{options.description}</AlertDialog.Description>
              )}
            </div>
          </div>
          <div className="mt-6 flex justify-end gap-2">
            <AlertDialog.Cancel asChild>
              <Button variant="secondary" size="sm">{options?.cancelLabel ?? t("cancel")}</Button>
            </AlertDialog.Cancel>
            <AlertDialog.Action asChild>
              <Button variant={options?.tone === "danger" ? "danger" : "primary"} size="sm" onClick={() => settle(true)}>
                {options?.confirmLabel ?? t("confirm")}
              </Button>
            </AlertDialog.Action>
          </div>
        </AlertDialog.Content>
      </AlertDialog.Portal>
    </AlertDialog.Root>
  );
}
