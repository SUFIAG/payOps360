import type { Metadata } from "next";
import { headers } from "next/headers";
import { connection } from "next/server";
import { Inter, Manrope, JetBrains_Mono, IBM_Plex_Sans_Arabic } from "next/font/google";
import { NextIntlClientProvider } from "next-intl";
import { getLocale, getMessages, getTranslations } from "next-intl/server";
import { directionOf } from "@/i18n/config";
import { Providers } from "./providers";
import "./globals.css";

// Inter for dense data, Manrope for headings, IBM Plex Sans Arabic for Arabic text.
const body = Inter({ subsets: ["latin"], variable: "--font-body" });
const heading = Manrope({ subsets: ["latin"], variable: "--font-heading" });
const code = JetBrains_Mono({ subsets: ["latin"], variable: "--font-code" });
const arabic = IBM_Plex_Sans_Arabic({ subsets: ["arabic"], weight: ["400", "500", "600", "700"], variable: "--font-arabic" });

export async function generateMetadata(): Promise<Metadata> {
  const t = await getTranslations("common.meta");
  return {
    title: { default: t("title"), template: "%s · PayOps360" },
    description: t("description"),
    robots: { index: false, follow: false },
  };
}

/**
 * Runs before first paint so the stored theme applies without a dark-to-light flash.
 * It carries this request's CSP nonce; the theme store keeps the class in sync afterwards.
 */
const THEME_SCRIPT = `try{var t=localStorage.getItem("payops-theme");document.documentElement.classList.toggle("dark",t!=="light")}catch(e){}`;

export default async function RootLayout({ children }: { children: React.ReactNode }) {
  // Render every page per request: the CSP nonce from proxy.ts only exists at request time.
  await connection();
  const [locale, messages, nonce] = await Promise.all([getLocale(), getMessages(), headers().then((h) => h.get("x-nonce") ?? undefined)]);
  return (
    <html
      lang={locale}
      dir={directionOf(locale)}
      // The app ships its own Arabic and English. Browser translators (Edge, Chrome) rewrite the DOM
      // before React hydrates, which breaks hydration and later updates, so opt out of them.
      translate="no"
      className={`notranslate dark ${body.variable} ${heading.variable} ${code.variable} ${arabic.variable}`}
      suppressHydrationWarning
    >
      <head>
        <meta name="google" content="notranslate" />
        <script nonce={nonce} suppressHydrationWarning dangerouslySetInnerHTML={{ __html: THEME_SCRIPT }} />
      </head>
      <body>
        <NextIntlClientProvider locale={locale} messages={messages}>
          <Providers>{children}</Providers>
        </NextIntlClientProvider>
      </body>
    </html>
  );
}
