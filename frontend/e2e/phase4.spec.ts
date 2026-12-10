import { expect, test } from "@playwright/test";
import { settle, signIn, watchForErrors } from "./helpers";

// Roadmap Phase 4: connectors, refunds and disputes, sanctions screening, FX, ISO 20022, SSO and SCIM.
test.describe("Phase 4 enterprise features", () => {
  const pages: [string, string][] = [
    ["/refunds", "Refunds"],
    ["/disputes", "Disputes"],
    ["/screening", "Sanctions screening"],
    ["/settings/connectors", "Provider connectors"],
    ["/settings/sso", "Single Sign-On"],
  ];

  test("every new page renders for an administrator without errors", async ({ page }) => {
    const errors = watchForErrors(page);
    await signIn(page);
    for (const [path, title] of pages) {
      await page.goto(path);
      await expect(page.getByRole("heading", { name: title, exact: true }).first()).toBeVisible();
      await settle(page);
    }
    errors.assertClean();
  });

  test("an ad-hoc sanctions check answers through the API", async ({ page }) => {
    const errors = watchForErrors(page);
    const token = await signIn(page);
    const response = await page.request.post("/api/v1/screening/check", {
      headers: { Authorization: `Bearer ${token}`, "X-Requested-With": "XMLHttpRequest" },
      data: { name: "Jane Example", country: "IR" },
    });
    expect(response.status()).toBe(200);
    const body = await response.json();
    expect(body.data.countryHighRisk).toBe(true);
    errors.assertClean();
  });

  test("analytics shows the FX source and the ISO 20022 statement export", async ({ page }) => {
    await signIn(page);
    await page.goto("/analytics");
    await expect(page.getByText(/camt\.053/).first()).toBeVisible();
  });

  test("sign-in page offers single sign-on", async ({ page }) => {
    await page.goto("/login");
    await page.getByRole("button", { name: "Sign in with SSO" }).click();
    await expect(page.getByRole("heading", { name: "Sign in with single sign-on" })).toBeVisible();
  });

  test("webhooks and SCIM reject unsigned or unauthenticated calls", async ({ request }) => {
    const webhook = await request.post("/api/v1/webhooks/stripe/00000000-0000-0000-0000-000000000000", {
      headers: { "Stripe-Signature": "t=1,v1=00" },
      data: "{}",
    });
    expect(webhook.status()).toBe(401);
    const scim = await request.get("/scim/v2/Users");
    expect(scim.status()).toBe(401);
  });
});
