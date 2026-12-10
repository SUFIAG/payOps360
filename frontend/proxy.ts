import { NextResponse } from "next/server";
import type { NextRequest } from "next/server";

/** Pages reachable without a session (sign-in and onboarding flows). */
const PUBLIC_PATHS = ["/login", "/forgot-password", "/reset-password", "/accept-invite", "/signup", "/verify-email", "/sso/callback", "/sso/continue", "/sso/saml", "/status"];

/**
 * Per-request Content Security Policy. Scripts run only when they carry this request's
 * nonce (Next.js adds it to its own scripts during rendering) or are loaded by such a
 * script ('strict-dynamic'). No 'unsafe-inline' for scripts, so injected markup cannot
 * execute. Styles keep 'unsafe-inline': React style attributes cannot carry a nonce,
 * and style injection is far less dangerous than script injection.
 */
export function contentSecurityPolicy(nonce: string, isDev: boolean, isHttps: boolean): string {
  return [
    "default-src 'self'",
    `script-src 'self' 'nonce-${nonce}' 'strict-dynamic'${isDev ? " 'unsafe-eval'" : ""}`,
    "style-src 'self' 'unsafe-inline'",
    "img-src 'self' data: blob:",
    "font-src 'self' data:",
    "connect-src 'self'",
    "frame-ancestors 'none'",
    "base-uri 'self'",
    "form-action 'self'",
    "object-src 'none'",
    // Only behind TLS: on plain-http local runs it would break every asset request.
    ...(isHttps ? ["upgrade-insecure-requests"] : []),
  ].join("; ");
}

/**
 * 1. Issues a fresh CSP nonce for every page request.
 * 2. Optimistic guard: visitors without a session hint cookie are sent to the login page
 *    before any console code loads. Real authorisation is enforced by the API on every request.
 */
export function proxy(request: NextRequest) {
  const hasSession = request.cookies.has("po_session");
  const { pathname } = request.nextUrl;
  const isPublic = PUBLIC_PATHS.some((p) => pathname === p || pathname.startsWith(p + "/"));

  if (!hasSession && !isPublic) {
    const url = new URL("/login", request.url);
    if (pathname !== "/") url.searchParams.set("next", pathname);
    return NextResponse.redirect(url);
  }

  const nonce = Buffer.from(crypto.randomUUID()).toString("base64");
  const isHttps = request.nextUrl.protocol === "https:" || request.headers.get("x-forwarded-proto") === "https";
  const csp = contentSecurityPolicy(nonce, process.env.NODE_ENV === "development", isHttps);
  // Next.js reads the nonce from the request's CSP header while rendering.
  const requestHeaders = new Headers(request.headers);
  requestHeaders.set("x-nonce", nonce);
  requestHeaders.set("Content-Security-Policy", csp);
  const response = NextResponse.next({ request: { headers: requestHeaders } });
  response.headers.set("Content-Security-Policy", csp);
  return response;
}

export const config = {
  matcher: [
    {
      source: "/((?!api|scim/|_next/static|_next/image|favicon.ico|icon.svg|brand).*)",
      // Prefetches render no HTML of their own and need no nonce.
      missing: [
        { type: "header", key: "next-router-prefetch" },
        { type: "header", key: "purpose", value: "prefetch" },
      ],
    },
  ],
};
