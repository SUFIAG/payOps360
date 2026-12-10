"use client";

import { useRef } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useTranslations } from "next-intl";
import { Upload } from "lucide-react";
import { errorMessage } from "@/lib/api/client";
import { bankRailApi } from "@/lib/api/phase5";
import { usePermission } from "@/lib/auth/session";
import { notify } from "@/lib/toast";
import { formatDateTime } from "@/lib/utils";
import { Badge, Button, Card, CardBody, CardHeader, Empty, ErrorNote, Skeleton } from "@/components/ui/primitives";

export function BankFilesCard() {
  const t = useTranslations("payouts.bank");
  const qc = useQueryClient();
  const canApprove = usePermission("PAYOUT_APPROVE");
  const input = useRef<HTMLInputElement>(null);
  const files = useQuery({ queryKey: ["payouts", "bank-files"], queryFn: bankRailApi.files });
  const upload = useMutation({
    mutationFn: bankRailApi.uploadStatus,
    onSuccess: (r) => { notify.success(t("uploaded", { ...r })); void qc.invalidateQueries({ queryKey: ["payouts"] }); },
    onError: (e) => notify.error(e),
  });
  return (
    <Card>
      <CardHeader title={t("title")} subtitle={t("subtitle")} actions={canApprove && (
        <>
          <input ref={input} type="file" accept=".xml,application/xml,text/xml" className="hidden" aria-label={t("upload")}
            onChange={(e) => { const f = e.target.files?.[0]; if (f) upload.mutate(f); e.target.value = ""; }} />
          <Button size="sm" variant="secondary" loading={upload.isPending} onClick={() => input.current?.click()} title={t("uploadHint")}>
            <Upload className="h-4 w-4" aria-hidden /> {t("upload")}
          </Button>
        </>
      )} />
      <CardBody>
        {files.isError && <ErrorNote message={errorMessage(files.error)} />}
        {!files.data ? <Skeleton className="h-24" /> : files.data.length === 0 ? <Empty title={t("empty")} /> : (
          <div className="overflow-x-auto">
            <table className="w-full text-sm">
              <thead className="text-xs text-muted"><tr><th className="py-2 text-start">{t("at")}</th><th className="text-start">{t("file")}</th><th className="text-start">{t("items")}</th><th className="text-start">{t("status")}</th><th className="text-start">{t("detail")}</th></tr></thead>
              <tbody>
                {files.data.map((f) => (
                  <tr key={f.id} className="border-t border-border">
                    <td className="ltr-nums py-2 text-xs">{formatDateTime(f.createdAt)}</td>
                    <td><Badge tone={f.direction === "OUT" ? "blue" : "brass"}>{t(`direction.${f.direction}`)}</Badge> <span dir="ltr" className="font-mono text-xs">{f.fileName}</span></td>
                    <td className="ltr-nums">{f.itemCount}</td>
                    <td><Badge tone={f.status === "REJECTED" ? "red" : "green"}>{f.status}</Badge></td>
                    <td dir="ltr" className="text-xs text-muted">{f.detail}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </CardBody>
    </Card>
  );
}
