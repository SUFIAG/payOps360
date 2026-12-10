import { expect, type Page } from "@playwright/test";

export const ADMIN_EMAIL = "admin@payops360.io";

export function adminPassword() {
  const password = process.env.PAYOPS_ADMIN_PASSWORD;
  if (!password) throw new Error("Set PAYOPS_ADMIN_PASSWORD to the seeded demo admin password");
  return password;
}

/** Signs in through the form and returns the access token the API issued (kept in memory by the app). */
export async function signIn(page: Page, next?: string): Promise<string | undefined> {
  await page.goto(next ? `/login?next=${encodeURIComponent(next)}` : "/login");
  await page.locator("#email").fill(ADMIN_EMAIL);
  await page.locator("#password").fill(adminPassword());
  const login = page.waitForResponse((r) => r.url().endsWith("/api/v1/auth/login"));
  await page.locator("button[type=submit]").click();
  const response = await login;
  return response.ok() ? (await response.json()).data?.accessToken : undefined;
}

/**
 * The console keeps a live SSE stream open, so "networkidle" never fires; wait for API calls to settle instead.
 * Live demo traffic can trigger refetches without end, so stop waiting after maxMs either way.
 */
export async function settle(page: Page, quietMs = 1500, maxMs = 15_000) {
  const started = Date.now();
  let last = Date.now();
  const touch = () => { last = Date.now(); };
  page.on("request", touch);
  page.on("requestfinished", touch);
  while (Date.now() - last < quietMs && Date.now() - started < maxMs) await page.waitForTimeout(250);
  page.off("request", touch);
  page.off("requestfinished", touch);
}

/** Collects console errors and failed API calls so a page that "renders" but is broken still fails. */
export function watchForErrors(page: Page) {
  const problems: string[] = [];
  page.on("pageerror", (e) => problems.push(`pageerror: ${e.message}`));
  page.on("response", (r) => {
    if (r.url().includes("/api/v1/") && r.status() >= 500) problems.push(`HTTP ${r.status()} ${r.url()}`);
  });
  return {
    assertClean: () => expect(problems, problems.join("\n")).toEqual([]),
  };
}
