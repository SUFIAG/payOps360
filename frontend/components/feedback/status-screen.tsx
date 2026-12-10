import Link from "next/link";
import { Logo } from "@/components/shell/logo";

/** Full-page message used by the 404 and error screens. */
export function StatusScreen({ code, title, body, actions, reference }: {
  code: string; title: string; body: string; actions: React.ReactNode; reference?: string;
}) {
  return (
    <main id="main" className="console-backdrop flex min-h-[70vh] flex-col items-center justify-center px-6 py-16 text-center">
      <Logo />
      <p className="mt-10 font-mono text-5xl font-semibold text-jade-400" aria-hidden>{code}</p>
      <h1 className="mt-4 font-display text-2xl font-semibold">{title}</h1>
      <p className="mt-2 max-w-md text-sm text-muted">{body}</p>
      {reference && <p className="mt-3 font-mono text-xs text-muted/80 ltr-nums">{reference}</p>}
      <div className="mt-8 flex flex-wrap justify-center gap-3">{actions}</div>
    </main>
  );
}

export function HomeLink({ label }: { label: string }) {
  return (
    <Link href="/dashboard" className="inline-flex h-10 items-center rounded-lg bg-jade-600 px-4 text-sm font-medium text-white hover:bg-jade-700">
      {label}
    </Link>
  );
}
