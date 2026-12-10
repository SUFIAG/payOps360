import { expect, test } from "@playwright/test";
import { adminPassword, ADMIN_EMAIL, signIn } from "./helpers";

test.describe("sign-in", () => {
  test("console pages redirect to login without a session", async ({ page }) => {
    await page.goto("/payments");
    await expect(page).toHaveURL(/\/login\?next=%2Fpayments/);
  });

  test("wrong password shows a generic error and stays on login", async ({ page }) => {
    await page.goto("/login");
    await page.locator("#email").fill(ADMIN_EMAIL);
    await page.locator("#password").fill(adminPassword() + "-wrong");
    await page.locator("button[type=submit]").click();
    await expect(page.getByRole("alert")).toBeVisible();
    await expect(page).toHaveURL(/\/login/);
  });

  test("admin signs in, lands on the dashboard and signs out", async ({ page }) => {
    await signIn(page);
    await expect(page).toHaveURL(/\/dashboard/);
    await page.getByText("Atlas Remit (Demo)").first().click();
    await page.getByRole("menuitem", { name: /sign out/i }).click();
    await expect(page).toHaveURL(/\/login/);
    await page.goto("/dashboard");
    await expect(page).toHaveURL(/\/login/);
  });

  for (const hostile of ["//evil.example", "/\\evil.example", "/\t/evil.example", "/%5Cevil.example", "https://evil.example"]) {
    test(`post-login redirect stays on site for ${hostile}`, async ({ page, baseURL }) => {
      await signIn(page, hostile);
      await page.waitForURL((url) => !url.pathname.startsWith("/login"));
      // Safe outcomes: the dashboard or a same-origin path. Never another host.
      const landed = new URL(page.url());
      expect(landed.origin).toBe(new URL(baseURL!).origin);
      expect(landed.pathname.startsWith("//")).toBe(false);
    });
  }

  test("post-login redirect honours a safe next path", async ({ page }) => {
    await signIn(page, "/providers");
    await expect(page).toHaveURL(/\/providers$/);
  });
});
