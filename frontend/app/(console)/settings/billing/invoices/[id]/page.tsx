"use client";

import Link from "next/link";
import { useParams } from "next/navigation";
import { useQuery } from "@tanstack/react-query";
import { useTranslations } from "next-intl";
import { QRCodeSVG } from "qrcode.react";
import { errorMessage } from "@/lib/api/client";
import { invoicesApi, type InvoiceParty } from "@/lib/api/invoices";
import { formatDate, formatMinor, formatNumber } from "@/lib/utils";
import { Button, Card, ErrorNote, Skeleton } from "@/components/ui/primitives";

/** Printable bilingual tax invoice / credit note with the ZATCA phase 1 QR code. */
export default function InvoiceDocumentPage() {
  const t = useTranslations("invoices.doc");
  const tb = useTranslations("billing");
  const { id } = useParams<{ id: string }>();
  const invoice = useQuery({ queryKey: ["invoices", "one", id], queryFn: () => invoicesApi.get(Number(id)) });
  const zatca = useQuery({ queryKey: ["invoices", "zatca", id], queryFn: () => invoicesApi.zatca(Number(id)) });
  if (invoice.isError) return <ErrorNote message={errorMessage(invoice.error)} />;
  if (!invoice.data) return <Skeleton className="h-96" />;
  const i = invoice.data;
  const money = (minor: number) => formatMinor(minor, i.currency);
  const title = i.kind === "CREDIT_NOTE" ? t("creditNote") : i.invoiceType === "SIMPLIFIED" ? t("simplified") : t("taxInvoice");
  return (
    <div className="space-y-4">
      <div className="flex justify-between print:hidden">
        <Link href="/settings/billing/invoices"><Button variant="ghost">{t("back")}</Button></Link>
        <div className="flex gap-2">
          {zatca.data && <Button variant="secondary" onClick={() => void invoicesApi.zatcaXml(Number(id))}>{t("xml")}</Button>}
          <Button onClick={() => window.print()}>{t("print")}</Button>
        </div>
      </div>
      <Card className="mx-auto max-w-3xl space-y-6 p-8 text-sm print:border-0 print:shadow-none">
        <header className="flex items-start justify-between gap-6">
          <div>
            <h1 className="text-xl font-semibold">{title}</h1>
            <p className="mt-1 font-mono" dir="ltr">{i.number}</p>
            {i.kind === "CREDIT_NOTE" && i.originalInvoiceId && <p className="text-muted">{t("creditFor", { id: i.originalInvoiceId })}</p>}
          </div>
          <div className="text-center">
            <QRCodeSVG value={zatca.data?.qrTlv ?? i.qrTlv} size={120} aria-label="ZATCA QR" />
            {zatca.data && <p className="mt-1 text-xs text-muted">{t(`zatca.${zatca.data.status}`)}</p>}
          </div>
        </header>
        <div className="grid gap-6 sm:grid-cols-2">
          <PartyBlock label={t("seller")} party={i.seller} />
          <PartyBlock label={t("buyer")} party={i.buyer} />
        </div>
        <dl className="grid grid-cols-2 gap-2 sm:grid-cols-4">
          <Fact label={t("issueDate")} value={formatDate(i.issuedAt)} />
          <Fact label={t("supplyDate")} value={formatDate(i.supplyDate)} />
          <Fact label={t("period")} value={i.period} />
          <Fact label={t("dueDate")} value={formatDate(i.dueDate)} />
        </dl>
        <table className="w-full">
          <thead className="border-b border-border text-xs text-muted">
            <tr><th className="py-2 text-start">{t("description")}</th><th className="text-end">{t("qty")}</th><th className="text-end">{t("unit")}</th><th className="text-end">{t("amount")}</th></tr>
          </thead>
          <tbody>
            {i.lines.map((l) => (
              <tr key={l.code} className="border-b border-border/50">
                <td className="py-2">{tb.has(`lines.${l.code}`) ? tb(`lines.${l.code}`) : l.code}</td>
                <td className="text-end ltr-nums">{formatNumber(l.quantity)}</td>
                <td className="text-end ltr-nums">{money(l.unitPriceMinor)}</td>
                <td className="text-end ltr-nums">{money(l.amountMinor)}</td>
              </tr>
            ))}
          </tbody>
          <tfoot>
            <tr><th colSpan={3} className="pt-3 text-start font-normal text-muted">{t("subtotal")}</th><td className="pt-3 text-end ltr-nums">{money(i.subtotalMinor)}</td></tr>
            <tr><th colSpan={3} className="text-start font-normal text-muted">{t("vatAmount")}</th><td className="text-end ltr-nums">{money(i.vatMinor)}</td></tr>
            <tr className="font-semibold"><th colSpan={3} className="pt-2 text-start">{t("total")}</th><td className="pt-2 text-end ltr-nums">{money(i.totalMinor)}</td></tr>
          </tfoot>
        </table>
        {i.paidAt && <p className="text-jade-500">{t("paidOn", { date: formatDate(i.paidAt), ref: i.paymentReference ?? "" })}</p>}
        {i.status === "VOIDED" && i.voidReason && <p className="text-danger">{t("voidedReason", { reason: i.voidReason })}</p>}
      </Card>
    </div>
  );
}

function PartyBlock({ label, party }: { label: string; party: InvoiceParty }) {
  const t = useTranslations("invoices.doc");
  return (
    <div className="space-y-0.5">
      <p className="text-xs uppercase tracking-wider text-muted">{label}</p>
      <p className="font-medium">{party.name}</p>
      {party.vatNumber && <p>{t("vat")}: <span dir="ltr">{party.vatNumber}</span></p>}
      {party.crNumber && <p>{t("cr")}: <span dir="ltr">{party.crNumber}</span></p>}
      {(party.address || party.city) && <p>{[party.address, party.city, party.postalCode, party.country].filter(Boolean).join(", ")}</p>}
    </div>
  );
}

function Fact({ label, value }: { label: string; value: string }) {
  return <div><dt className="text-xs text-muted">{label}</dt><dd dir="ltr" className="text-start">{value}</dd></div>;
}
