import { expect, test } from "@playwright/test";
import { settle, signIn, watchForErrors } from "./helpers";

test.describe("console", () => {
  let token: string | undefined;

  test.beforeEach(async ({ page }) => {
    token = await signIn(page);
    await expect(page).toHaveURL(/\/dashboard/);
  });

  const pages = ["/dashboard", "/payments", "/providers", "/alerts", "/incidents", "/analytics",
    "/reconciliation", "/admin/users", "/admin/audit", "/settings/security", "/settings/notifications",
    "/settings/preferences", "/settings/billing", "/copilot"];
  for (const path of pages) {
    test(`${path} renders without errors`, async ({ page }) => {
      const errors = watchForErrors(page);
      await page.goto(path);
      await expect(page).toHaveURL(new RegExp(path.replace(/\//g, "\/")));
      await expect(page.locator("main")).toBeVisible();
      await settle(page);
      errors.assertClean();
    });
  }

  test("payment list opens a payment's detail page", async ({ page }) => {
    await page.goto("/payments");
    const first = page.locator("a[href^='/payments/PAY-']").first();
    await expect(first).toBeVisible();
    const href = await first.getAttribute("href");
    await first.click();
    await expect(page).toHaveURL(new RegExp(`${href}$`));
    await expect(page.getByText(href!.split("/").pop()!).first()).toBeVisible();
  });

  test("audit chain verifies as intact", async ({ page }) => {
    expect(token).toBeTruthy();
    const response = await page.request.get("/api/v1/audit/verify", {
      headers: { Authorization: `Bearer ${token}`, "X-Requested-With": "XMLHttpRequest" },
    });
    expect(response.ok()).toBeTruthy();
    expect((await response.json()).data.intact).toBe(true);
  });
});
