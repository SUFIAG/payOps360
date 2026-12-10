import { expect, test } from "@playwright/test";
import { settle, signIn, watchForErrors } from "./helpers";

const XHR = { "X-Requested-With": "XMLHttpRequest" };

// Phase 5 (payouts, fraud, AML, routing, operations, public status) and Phase 6
// (double-entry ledger, KYC and PEP, tax invoices).
test.describe("Phase 5 and 6 features", () => {
  const pages: [string, string][] = [
    ["/payouts", "Payouts"],
    ["/fraud", "Fraud review"],
    ["/aml", "AML monitoring"],
    ["/settings/routing", "Smart routing"],
    ["/settings/operations", "Operations and status"],
    ["/ledger", "Ledger"],
    ["/kyc", "KYC"],
    ["/settings/billing/invoices", "Invoices"],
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

  test("the public status page needs no sign-in", async ({ page }) => {
    const errors = watchForErrors(page);
    await page.goto("/status");
    await expect(page.locator("h1").first()).toBeVisible();
    errors.assertClean();
  });

  test("the ledger trial balance is balanced", async ({ page }) => {
    const token = await signIn(page);
    const response = await page.request.get("/api/v1/ledger/trial-balance", {
      headers: { Authorization: `Bearer ${token}`, ...XHR },
    });
    expect(response.status()).toBe(200);
    expect((await response.json()).data.balanced).toBe(true);
  });

  test("a KYC profile created in the console is risk-rated and appears in the list", async ({ page }) => {
    const errors = watchForErrors(page);
    const token = await signIn(page);
    const ref = `E2E-${Date.now()}`;
    const created = await page.request.put("/api/v1/kyc/profiles", {
      headers: { Authorization: `Bearer ${token}`, ...XHR },
      data: { customerRef: ref, partyType: "INDIVIDUAL", fullName: "E2E Customer", country: "SA", dateOfBirth: "1990-01-01" },
    });
    expect(created.status()).toBe(200);
    expect(["LOW", "MEDIUM", "HIGH"]).toContain((await created.json()).data.riskLevel);
    await page.goto("/kyc");
    await expect(page.getByText(ref).first()).toBeVisible();
    await settle(page);
    errors.assertClean();
  });

  test("the invoice list loads for the tenant", async ({ page }) => {
    const token = await signIn(page);
    const response = await page.request.get("/api/v1/billing/invoices", {
      headers: { Authorization: `Bearer ${token}`, ...XHR },
    });
    expect(response.status()).toBe(200);
    expect(Array.isArray((await response.json()).data)).toBe(true);
  });

  test("KYC webhooks reject unsigned calls, generic and Sumsub", async ({ request }) => {
    const id = "00000000-0000-0000-0000-000000000000";
    const generic = await request.post(`/api/v1/webhooks/kyc/${id}`, {
      headers: { "X-PayOps-Signature": "t=1,v1=00" },
      data: "{}",
    });
    expect(generic.status()).toBe(401);
    const sumsub = await request.post(`/api/v1/webhooks/kyc/${id}/sumsub`, {
      headers: { "X-Payload-Digest": "00", "X-Payload-Digest-Alg": "HMAC_SHA256_HEX" },
      data: "{}",
    });
    expect(sumsub.status()).toBe(401);
  });

  test("the Phase 6 pages render in Arabic with no missing message keys", async ({ page }) => {
    // Language switch plus three pages, each settled: more than the default 60 s on a cold dev server.
    test.setTimeout(150_000);
    await signIn(page);
    await expect(page).toHaveURL(/\/dashboard/);
    try {
      await page.getByTestId("language-switch").click();
      await expect(page.locator("html")).toHaveAttribute("lang", "ar");
      for (const path of ["/ledger", "/kyc", "/settings/billing/invoices"]) {
        const errors = watchForErrors(page);
        await page.goto(path);
        await expect(page.locator("html")).toHaveAttribute("dir", "rtl");
        await settle(page);
        const text = await page.locator("main").innerText();
        expect(text, path).not.toMatch(/\b(common|ledger|kyc|invoices|billing)\.[a-z][A-Za-z.]+/);
        errors.assertClean();
      }
    } finally {
      // Restore English so later tests run in English.
      await page.goto("/dashboard");
      if ((await page.locator("html").getAttribute("lang")) === "ar") {
        await page.getByTestId("language-switch").click();
        await expect(page.locator("html")).toHaveAttribute("lang", "en");
      }
    }
  });
});
