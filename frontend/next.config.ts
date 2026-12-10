import path from "node:path";
import type { NextConfig } from "next";
import createNextIntlPlugin from "next-intl/plugin";

// Locale comes from a cookie, not the URL (see i18n/request.ts).
const withNextIntl = createNextIntlPlugin("./i18n/request.ts");

// Pin the workspace root to this folder so a stray lockfile higher up the disk never
// changes what goes into the standalone bundle (server.js must sit at its top level).
const projectRoot = path.resolve(__dirname);

const backend = process.env.BACKEND_URL ?? "http://localhost:8417";

// Fallback CSP for responses the proxy does not handle (static assets, prefetches, API).
// Pages get a stricter per-request nonce policy from proxy.ts, which overrides this one.
const fallbackCsp = [
  "default-src 'self'",
  "script-src 'self'",
  "style-src 'self' 'unsafe-inline'",
  "img-src 'self' data: blob:",
  "font-src 'self' data:",
  "connect-src 'self'",
  "frame-ancestors 'none'",
  "base-uri 'self'",
  "form-action 'self'",
  "object-src 'none'",
].join("; ");

const nextConfig: NextConfig = {
  // Self-contained server bundle for the Docker image (see Dockerfile).
  output: "standalone",
  outputFileTracingRoot: projectRoot,
  turbopack: { root: projectRoot },
  poweredByHeader: false,
  devIndicators: false,
  reactStrictMode: true,
  // The browser only talks to this origin; API calls are proxied so the
  // refresh-token cookie stays first-party (SameSite=Strict, HttpOnly).
  async rewrites() {
    return [
      { source: "/api/v1/:path*", destination: `${backend}/api/v1/:path*` },
      // SCIM 2.0 provisioning from the customer's identity provider (bearer token, checked by the API).
      { source: "/scim/v2/:path*", destination: `${backend}/scim/v2/:path*` },
    ];
  },
  async headers() {
    return [
      {
        source: "/:path*",
        headers: [
          { key: "Content-Security-Policy", value: fallbackCsp },
          { key: "X-Frame-Options", value: "DENY" },
          { key: "X-Content-Type-Options", value: "nosniff" },
          { key: "Referrer-Policy", value: "no-referrer" },
          { key: "Strict-Transport-Security", value: "max-age=31536000; includeSubDomains" },
          { key: "Permissions-Policy", value: "camera=(), microphone=(), geolocation=(), payment=()" },
          { key: "Cross-Origin-Opener-Policy", value: "same-origin" },
        ],
      },
    ];
  },
};

export default withNextIntl(nextConfig);
