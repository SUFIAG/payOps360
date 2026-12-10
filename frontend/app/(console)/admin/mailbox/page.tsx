"use client";

import { useState } from "react";
import { useQuery } from "@tanstack/react-query";
import { useTranslations } from "next-intl";
import { ExternalLink, Inbox, Lock, RefreshCw } from "lucide-react";
import { Badge, Button, Card, CardBody, CardHeader, Empty, ErrorNote, PageHeader, Skeleton, type Tone } from "@/components/ui/primitives";
import { devApi } from "@/lib/api/endpoints";
import { ApiRequestError, errorMessage } from "@/lib/api/client";
import { usePermission } from "@/lib/auth/session";
import { cn, formatDateTime, humanize, timeAgo } from "@/lib/utils";
import type { MailboxMessage, MailStatus } from "@/types/api";

const STATUS_TONE: Record<MailStatus, Tone> = { PENDING: "amber", SENT: "jade", LOGGED: "blue", FAILED: "red" };
const URL_PATTERN = /(https?:\/\/[^\s<>"]+)/g;

function useMailLabel() {
  const t = useTranslations("admin.mailbox");
  return (group: "status" | "categories", value: string) =>
    t.has(`${group}.${value}`) ? t(`${group}.${value}`) : humanize(value);
}

/** Renders the plain-text body with links made clickable (no HTML is injected). The body is data: its own direction. */
function TextBody({ text }: { text: string }) {
  return (
    <pre dir="auto" className="whitespace-pre-wrap break-words rounded-xl border border-border bg-surface-2 p-4 text-start font-sans text-sm leading-relaxed">
      {text.split(URL_PATTERN).map((part, i) =>
        i % 2 === 1
          ? <a key={i} href={part} dir="ltr" className="break-all text-jade-400 underline underline-offset-2" target="_blank" rel="noreferrer">{part}</a>
          : <span key={i}>{part}</span>,
      )}
    </pre>
  );
}

function MessageDetail({ message }: { message: MailboxMessage }) {
  const t = useTranslations("admin.mailbox");
  const label = useMailLabel();
  const links = [...new Set(message.textBody?.match(URL_PATTERN) ?? [])];
  return (
    <div className="space-y-4">
      <div>
        <h2 dir="auto" className="text-start font-display text-lg font-semibold">{message.subject}</h2>
        <p className="mt-1 text-xs text-muted">
          {t("to")} <span dir="ltr" className="font-medium text-foreground">{message.recipient}</span> · {formatDateTime(message.createdAt)} · {label("categories", message.category)}
        </p>
      </div>
      {links.length > 0 && (
        <ul className="flex flex-wrap gap-2" aria-label={t("links")}>
          {links.map((href) => (
            <li key={href}>
              <Button asChild size="sm" variant="outline">
                <a href={href} target="_blank" rel="noreferrer" dir="ltr"><ExternalLink className="h-3.5 w-3.5" aria-hidden /> {new URL(href).pathname}</a>
              </Button>
            </li>
          ))}
        </ul>
      )}
      {message.lastError && <ErrorNote message={t("lastError", { error: message.lastError })} />}
      {message.textBody ? <TextBody text={message.textBody} /> : <p className="text-sm text-muted">{t("redacted")}</p>}
    </div>
  );
}

function Mailbox() {
  const t = useTranslations("admin.mailbox");
  const label = useMailLabel();
  const mailbox = useQuery({ queryKey: ["dev-mailbox"], queryFn: () => devApi.mailbox(50), refetchInterval: 5000, retry: false });
  const [selectedId, setSelectedId] = useState<string | null>(null);
  const messages = mailbox.data ?? [];
  const selected = messages.find((m) => m.id === selectedId) ?? messages[0];

  if (mailbox.error instanceof ApiRequestError && mailbox.error.status === 404) {
    return <Card><Empty icon={<Inbox className="h-8 w-8" />} title={t("unavailable.title")} hint={t("unavailable.hint")} /></Card>;
  }

  return (
    <>
      <PageHeader
        title={t("title")}
        subtitle={t("subtitle")}
        actions={<Button variant="secondary" onClick={() => mailbox.refetch()} loading={mailbox.isFetching}><RefreshCw className="h-4 w-4" aria-hidden /> {t("refresh")}</Button>}
      />
      <ErrorNote message={mailbox.isError ? errorMessage(mailbox.error) : null} />
      <div className="grid gap-6 lg:grid-cols-[minmax(280px,380px)_1fr]">
        <Card>
          <CardHeader title={t("recent")} subtitle={t("count", { count: messages.length })} icon={<Inbox className="h-4 w-4" />} />
          <CardBody className="space-y-1 p-3">
            {mailbox.isLoading && Array.from({ length: 4 }).map((_, i) => <Skeleton key={i} className="h-14" />)}
            {!mailbox.isLoading && messages.length === 0 && <Empty title={t("empty.title")} hint={t("empty.hint")} />}
            <ul className="space-y-1" aria-label={t("listLabel")}>
              {messages.map((m) => (
                <li key={m.id}>
                  <button
                    type="button"
                    onClick={() => setSelectedId(m.id)}
                    aria-current={selected?.id === m.id ? "true" : undefined}
                    className={cn("w-full rounded-lg px-3 py-2.5 text-start transition-colors cursor-pointer",
                      selected?.id === m.id ? "bg-surface-2 ring-1 ring-border" : "hover:bg-surface-2/60")}
                  >
                    <div className="flex items-center justify-between gap-2">
                      <p dir="auto" className="truncate text-sm font-medium">{m.subject}</p>
                      <Badge tone={STATUS_TONE[m.status]}>{label("status", m.status)}</Badge>
                    </div>
                    <p className="mt-0.5 truncate text-xs text-muted"><span dir="ltr">{m.recipient}</span> · {timeAgo(m.createdAt)}</p>
                  </button>
                </li>
              ))}
            </ul>
          </CardBody>
        </Card>
        <Card>
          <CardBody>{selected ? <MessageDetail message={selected} /> : <Empty icon={<Inbox className="h-8 w-8" />} title={t("selectMessage")} />}</CardBody>
        </Card>
      </div>
    </>
  );
}

export default function MailboxPage() {
  const t = useTranslations("admin.restricted");
  const allowed = usePermission("USER_MANAGE");
  if (!allowed) {
    return <Card><Empty icon={<Lock className="h-8 w-8" />} title={t("title")} hint={t("mailbox")} /></Card>;
  }
  return <Mailbox />;
}
