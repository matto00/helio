import { expect, test, type Page } from "@playwright/test";

import { THEMES, setTheme } from "./support/hel2034-spacing";
import { registerSheetsOwner } from "./support/hel514Sheets";

// HEL-2181: the Add source modal picks a connector brand from accessible tiles (radio semantics, arrow keys move and
// select), loaded from GET /api/connector-brands. Real layout and focus, so jsdom is not enough.
// HEL-2216 / HEL-564 / HEL-2252 / HEL-568 / HEL-604 / HEL-2257 / HEL-542 set-up: both tests expect all 14 tiles, the flagged ones included, and their
// flags (googleSheets, gcsSource, bigquerySource, s3Source, webhookSource, twitchSource, snowflakeSource) are on for the owner tier only on the e2e
// backend, so the users are owners (a lane needs its lane DATABASE_URL/DB_USER exported; see hel2216-feature-flag-sheets-tile.spec.ts).
const AUTH = {
  prefix: "hel2181",
  displayName: "HEL-2181",
  domain: "example.test",
  isolate: true,
} as const;

async function openAddSource(page: Page): Promise<void> {
  await page.goto("/sources");
  await page.locator("#app-main-content").getByRole("button", { name: "Add source" }).click();
  await page.getByRole("dialog").waitFor();
}

async function horizontalOverflow(page: Page): Promise<number> {
  return page.evaluate(() => {
    const dialog = document.querySelector("dialog[open]");
    const widest = Math.max(
      document.documentElement.scrollWidth - document.documentElement.clientWidth,
      dialog ? dialog.scrollWidth - dialog.clientWidth : 0,
    );
    return widest;
  });
}

test.describe("HEL-2181 add-source brand tiles", () => {
  test("loads the brands (never connector-types) and arrows CSV, Manual, SQL keep focus, both themes", async ({
    page,
    request,
  }) => {
    test.setTimeout(120_000);
    await registerSheetsOwner(page, request, { ...AUTH, label: "arrows" });
    const urls: string[] = [];
    page.on("request", (req) => {
      if (req.url().includes("/api/connector")) urls.push(new URL(req.url()).pathname);
    });
    for (const theme of THEMES) {
      await page.goto("/sources");
      await setTheme(page, theme);
      await openAddSource(page);
      const group = page.getByRole("radiogroup", { name: "Source type" });
      await expect(group.getByRole("radio")).toHaveCount(14);
      await expect(group.getByRole("radio", { name: "Incoming webhook" })).toHaveCount(1);
      await expect(group.getByRole("radio", { name: "Twitch" })).toHaveCount(1);
      await expect(group.getByRole("radio", { name: "Snowflake" })).toHaveCount(1);
      await expect(group.getByRole("radio", { name: "Google Cloud Storage" })).toHaveCount(1);
      await expect(group.getByRole("radio", { name: "Amazon S3" })).toHaveCount(1);
      await group.getByRole("radio", { name: "CSV File" }).click();
      await group.getByRole("radio", { name: "CSV File" }).focus();
      await page.keyboard.press("ArrowRight");
      await expect(group.getByRole("radio", { name: "Manual" })).toBeChecked();
      await expect(group.getByRole("radio", { name: "Manual" })).toBeFocused();
      await page.keyboard.press("ArrowRight");
      await expect(group.getByRole("radio", { name: "SQL Database" })).toBeChecked();
      await expect(group.getByRole("radio", { name: "SQL Database" })).toBeFocused();
      await expect(page.locator("#sql-host")).toBeVisible();
      await page.keyboard.press("Escape");
    }
    expect(urls).toContain("/api/connector-brands");
    expect(urls).not.toContain("/api/connector-types");
  });

  test("390px: every tile is visible and neither the picker nor the REST form scrolls sideways", async ({
    page,
    request,
  }) => {
    test.setTimeout(120_000);
    await registerSheetsOwner(page, request, { ...AUTH, label: "phone" });
    await page.setViewportSize({ width: 390, height: 844 });
    for (const theme of THEMES) {
      await page.goto("/sources");
      await setTheme(page, theme);
      await openAddSource(page);
      const group = page.getByRole("radiogroup", { name: "Source type" });
      for (const radio of await group.getByRole("radio").all()) await expect(radio).toBeVisible();
      expect(await horizontalOverflow(page), `${theme} picker`).toBeLessThanOrEqual(0);
      await group.getByRole("radio", { name: "REST API" }).click();
      await expect(page.getByLabel("Source name")).toBeVisible();
      expect(await horizontalOverflow(page), `${theme} REST form`).toBeLessThanOrEqual(0);
      await page.keyboard.press("Escape");
    }
  });
});
