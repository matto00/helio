import { expect, test, type Page } from "@playwright/test";

import { registerAndLogin } from "./support/auth";
import { evidencePath } from "./support/evidencePath";
import { setTheme, type Theme } from "./support/hel2034-spacing";

// HEL-2213: the REST source form's connector picker, when the connector list fails to load. A failed load shows the failure with a
// Retry (never "No REST Connector yet", which says the list loaded and is empty); Retry reloads the list and keeps what was typed.
// Every GET /api/connectors is failed until Retry is pressed, so an incidental earlier fetch cannot turn the test green.
// HEL2213_SHOT=1 writes a screenshot per state under the gitignored e2e-evidence/HEL-2213.
const AUTH = { prefix: "hel2213", displayName: "HEL-2213", isolate: true } as const;
const VIEWPORTS = [
  { name: "desktop", size: { width: 1280, height: 800 } },
  { name: "phone", size: { width: 390, height: 844 } },
] as const;
const THEMES: Theme[] = ["light", "dark"];

async function shot(page: Page, name: string): Promise<void> {
  if (!process.env.HEL2213_SHOT) return;
  await page.screenshot({ path: evidencePath("HEL-2213", `${name}.png`) });
}

async function openRestForm(page: Page, theme: Theme): Promise<void> {
  await page.goto("/sources");
  await setTheme(page, theme);
  await page.goto("/sources");
  await page.locator("#app-main-content").getByRole("button", { name: "Add source" }).click();
  await page.getByRole("dialog").waitFor();
}

for (const vp of VIEWPORTS) {
  for (const theme of THEMES) {
    test(`REST form, failed connector list, ${vp.name} ${theme}: failure + Retry, then the picker with the fields kept`, async ({
      page,
      request,
    }) => {
      test.setTimeout(120_000);
      await registerAndLogin(page, request, { ...AUTH, label: `fail-${vp.name}-${theme}` });
      await page.setViewportSize(vp.size);
      let retried = false;
      let gets = 0;
      await page.route("**/api/connectors", async (route) => {
        if (route.request().method() !== "GET") return route.fallback();
        gets += 1;
        if (retried) return route.fallback();
        return route.fulfill({ status: 500, json: { error: "down" } });
      });
      await openRestForm(page, theme);

      await expect(page.getByText("Your connectors could not be loaded.")).toBeVisible();
      await expect(page.getByText(/No REST Connector yet/)).toHaveCount(0);
      await expect(page.getByText("+ Create new Connector")).toHaveCount(0);
      await page.getByLabel("Source name").fill("Sales API");
      await page.getByLabel("JSON path").fill("data.items");
      await shot(page, `${vp.name}-${theme}-failed`);

      const getsBefore = gets;
      retried = true;
      await page.getByRole("button", { name: "Retry" }).click();
      // A new user has no connector: the list loaded and is empty, so the empty state is now the truthful one.
      await expect(page.getByText(/No REST Connector yet/)).toBeVisible();
      await expect(page.getByText("Your connectors could not be loaded.")).toHaveCount(0);
      expect(gets, "Retry asked for the list again").toBeGreaterThan(getsBefore);
      await expect(page.getByLabel("Source name")).toHaveValue("Sales API");
      await expect(page.getByLabel("JSON path")).toHaveValue("data.items");
      await shot(page, `${vp.name}-${theme}-retried`);
    });
  }
}

test("REST form, a list that loaded and is empty: the empty state, no failure", async ({
  page,
  request,
}) => {
  await registerAndLogin(page, request, { ...AUTH, label: "empty" });
  await openRestForm(page, "light");
  await expect(page.getByText(/No REST Connector yet/)).toBeVisible();
  await expect(page.getByText("Your connectors could not be loaded.")).toHaveCount(0);
  await expect(page.getByRole("button", { name: "Retry" })).toHaveCount(0);
});
