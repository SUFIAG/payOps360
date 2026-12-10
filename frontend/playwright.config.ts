import { defineConfig, devices } from "@playwright/test";

/**
 * End-to-end tests for the main console flows. They need a running backend with the
 * dev profile (demo tenant) and the web console:
 *
 *   E2E_BASE_URL     console URL (default http://localhost:3417)
 *   PAYOPS_ADMIN_PASSWORD  password of the seeded admin@payops360.io
 *   E2E_BROWSER_CHANNEL    optional, e.g. "msedge" to use an installed browser instead of
 *                          the bundled Chromium (npx playwright install chromium)
 */
export default defineConfig({
  testDir: "./e2e",
  timeout: 60_000,
  expect: { timeout: 15_000 },
  fullyParallel: false,
  workers: 1,
  retries: process.env.CI ? 1 : 0,
  forbidOnly: !!process.env.CI,
  reporter: process.env.CI ? [["github"], ["html", { open: "never" }]] : [["list"]],
  use: {
    baseURL: process.env.E2E_BASE_URL ?? "http://localhost:3417",
    trace: "retain-on-failure",
    screenshot: "only-on-failure",
  },
  projects: [
    {
      name: "chromium",
      use: { ...devices["Desktop Chrome"], viewport: { width: 1440, height: 900 }, channel: process.env.E2E_BROWSER_CHANNEL },
    },
  ],
});
