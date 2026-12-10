"use client";

import { useEffect, useState } from "react";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { TooltipProvider } from "@radix-ui/react-tooltip";
import { useLocale } from "next-intl";
import { Toaster } from "sonner";
import { useTheme } from "@/components/shell/theme";
import { ConfirmHost } from "@/components/ui/confirm";
import { I18nBridge } from "@/components/shell/i18n-bridge";
import { ApiRequestError } from "@/lib/api/client";
import { directionOf } from "@/i18n/config";

export function Providers({ children }: { children: React.ReactNode }) {
  const [client] = useState(
    () =>
      new QueryClient({
        defaultOptions: {
          queries: {
            staleTime: 15_000,
            refetchOnWindowFocus: false,
            retry: (count, error) => !(error instanceof ApiRequestError && error.status < 500) && count < 2,
          },
        },
      }),
  );
  const init = useTheme((s) => s.init);
  const theme = useTheme((s) => s.theme);
  const locale = useLocale();
  useEffect(() => init(), [init]);

  return (
    <QueryClientProvider client={client}>
      <I18nBridge />
      <TooltipProvider delayDuration={200}>{children}</TooltipProvider>
      <ConfirmHost />
      <Toaster
        theme={theme}
        dir={directionOf(locale)}
        position={directionOf(locale) === "rtl" ? "bottom-left" : "bottom-right"}
        richColors
        closeButton
        toastOptions={{ className: "font-sans" }}
      />
    </QueryClientProvider>
  );
}
