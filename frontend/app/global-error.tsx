"use client";

/**
 * Last-resort boundary when the root layout itself fails, so no translations or providers
 * are available: a bilingual static message.
 */
export default function GlobalError({ error, unstable_retry }: { error: Error & { digest?: string }; unstable_retry: () => void }) {
  return (
    <html lang="en">
      <body style={{ fontFamily: "system-ui, sans-serif", background: "#141518", color: "#eeece7", display: "grid", placeItems: "center", minHeight: "100vh", margin: 0 }}>
        <title>PayOps360</title>
        <main style={{ textAlign: "center", padding: 24 }}>
          <h1 style={{ fontSize: 22 }}>Something went wrong</h1>
          <p dir="rtl" lang="ar" style={{ fontSize: 18 }}>حدث خطأ غير متوقع</p>
          {error.digest && <p style={{ fontFamily: "monospace", fontSize: 12, opacity: 0.7 }}>{error.digest}</p>}
          <button onClick={unstable_retry} style={{ marginTop: 16, padding: "8px 16px", borderRadius: 8, border: "1px solid #34373e", background: "#17996f", color: "#fff", cursor: "pointer" }}>
            Try again · إعادة المحاولة
          </button>
        </main>
      </body>
    </html>
  );
}
