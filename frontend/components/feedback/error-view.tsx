"use client";

import { useEffect } from "react";
import { useTranslations } from "next-intl";
import { RotateCcw } from "lucide-react";
import { Button } from "@/components/ui/primitives";
import { HomeLink, StatusScreen } from "./status-screen";

/** Shared body of the route error boundaries (error.tsx). */
export function ErrorView({ error, retry }: { error: Error & { digest?: string }; retry: () => void }) {
  const t = useTranslations("common.errorPage");
  useEffect(() => {
    console.error(error);
  }, [error]);
  return (
    <StatusScreen
      code="500"
      title={t("title")}
      body={t("body")}
      reference={error.digest ? t("reference", { id: error.digest }) : undefined}
      actions={
        <>
          <Button onClick={retry} variant="secondary"><RotateCcw className="h-4 w-4" aria-hidden />{t("retry")}</Button>
          <HomeLink label={t("home")} />
        </>
      }
    />
  );
}
