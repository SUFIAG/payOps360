import { expect, test } from "@playwright/test";
import { settle, signIn, watchForErrors } from "./helpers";

/**
 * Phase 3: Arabic/RTL, regional preferences, plans and billing, error pages.
 * The language test changes the admin's saved preference, so it always switches back to
 * English (tests run in one worker, one after the other).
 */
test.describe("GCC readiness", () => {
  test("switching to Arabic renders the console right-to-left, in Arabic, on every main page", async ({ page }) => {
    await signIn(page);
    await expect(page).toHaveURL(/\/dashboard/);
    try {
      await page.getByTestId("language-switch").click();
      await expect(page.locator("html")).toHaveAttribute("dir", "rtl");
      await expect(page.locator("html")).toHaveAttribute("lang", "ar");
      await expect(page.getByRole("link", { name: "المدفوعات" }).first()).toBeVisible();

      for (const path of ["/payments", "/alerts", "/incidents", "/reconciliation", "/analytics", "/admin/audit",
        "/settings/billing", "/settings/preferences"]) {
        const errors = watchForErrors(page);
        await page.goto(path);
        await expect(page.locator("html")).toHaveAttribute("dir", "rtl");
        await expect(page.locator("main")).toBeVisible();
        await settle(page);
        // No untranslated message keys leaked into the page (next-intl renders missing keys as "namespace.key").
        const text = await page.locator("main").innerText();
        expect(text, path).not.toMatch(/\b(common|shell|payments|alerts|incidents|reconciliation|analytics|admin|billing|preferences)\.[a-z][A-Za-z.]+/);
        errors.assertClean();
      }

      // The choice survives a reload (cookie and saved preference).
      await page.reload();
      await expect(page.locator("html")).toHaveAttribute("dir", "rtl");
    } finally {
      // Restore English through the same switch, so later tests run in English.
      await page.goto("/dashboard");
      if ((await page.locator("html").getAttribute("lang")) === "ar") {
        await page.getByTestId("language-switch").click();
        await expect(page.locator("html")).toHaveAttribute("lang", "en");
      }
    }
    await page.goto("/dashboard");
    await expect(page.locator("html")).toHaveAttribute("dir", "ltr");
  });

  test("sign-in page offers Arabic without a session", async ({ page }) => {
    await page.context().clearCookies();
    await page.goto("/login");
    await page.getByTestId("auth-language-switch").click();
    await expect(page.locator("html")).toHaveAttribute("dir", "rtl");
    await page.getByTestId("auth-language-switch").click();
    await expect(page.locator("html")).toHaveAttribute("dir", "ltr");
  });

  test("billing page shows the plan, usage and a VAT-inclusive estimate in SAR", async ({ page }) => {
    await signIn(page);
    await page.goto("/settings/billing");
    await expect(page.getByRole("heading", { name: "Plan & Billing" })).toBeVisible();
    await expect(page.getByTestId("billing-total")).toContainText("SAR");
    await expect(page.getByText("VAT (15%)")).toBeVisible();
  });

  test("unknown pages show the 404 screen", async ({ page }) => {
    await signIn(page);
    await page.goto("/this-page-does-not-exist");
    await expect(page.getByRole("heading", { name: "Page not found" })).toBeVisible();
  });

  test("keyboard users can skip straight to the main content", async ({ page }) => {
    await signIn(page);
    await page.goto("/dashboard");
    await expect(page.locator("main")).toBeVisible();
    await page.keyboard.press("Tab");
    await expect(page.getByRole("link", { name: "Skip to main content" })).toBeFocused();
  });
});
