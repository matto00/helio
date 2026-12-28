import { randomUUID } from "node:crypto";

import { expect, test, type Page } from "@playwright/test";

import { currentUserId, registerAndLogin } from "./support/auth";
import { psql } from "./support/db.cjs";
import { evidencePath } from "./support/evidencePath";
import { setUserTierForTest } from "./support/historySeed";

// HEL-587: the "Of these, read" choice of the Cloud Storage and S3 forms, how a newest source reads in the sources list and detail header,
// and the line naming the file a preview read, at desktop and 390 px in both themes, against the real backend (both flags on for the owner
// tier only). No storage endpoint is contacted: nothing is submitted, the sources are seeded rows, and the preview answer is stubbed in the
// browser. A single-object preview is stubbed the way the endpoint answers it today: raw rows, a nested object left as it is.

const AUTH = {
  prefix: "hel587",
  displayName: "HEL-587",
  domain: "example.test",
  isolate: true,
} as const;

const VENDORS = [
  { tile: "Google Cloud Storage", id: "gcs", permission: "storage.objects.list" },
  { tile: "Amazon S3", id: "s3", permission: "s3:ListBucket" },
] as const;

const WRITTEN_AT = "2026-12-24T06:00:00Z";
const NEWEST_KEY = "exports/daily/2026/12/orders-export-2026-12-24-060000-full.csv";

async function openForm(page: Page, tile: string) {
  await page.goto("/sources");
  await page.locator("#app-main-content").getByRole("button", { name: "Add source" }).click();
  const dialog = page.getByRole("dialog");
  await dialog.waitFor();
  await dialog
    .getByRole("radiogroup", { name: "Source type" })
    .getByRole("radio", { name: tile })
    .click();
  return dialog;
}

async function expectNoSidewaysScroll(page: Page) {
  const overflow = await page.evaluate(() =>
    Math.max(
      document.documentElement.scrollWidth - window.innerWidth,
      ...[...document.querySelectorAll("dialog[open] *")].map((el) =>
        Math.ceil(el.getBoundingClientRect().right - window.innerWidth),
      ),
    ),
  );
  expect(overflow).toBeLessThanOrEqual(0);
}

function seedSource(userId: string, name: string, extra: Record<string, string>): string {
  const id = randomUUID();
  const config = JSON.stringify({
    bucket: "my-bucket",
    region: "us-east-1",
    credentialId: "none",
    ...extra,
  });
  psql(
    `INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at)
     VALUES ('${id}', '${name}', 's3', '${config}', '${userId}', now(), now());`,
    { label: "hel587", anchorUserId: userId },
  );
  return id;
}

async function openSource(page: Page, name: string) {
  await page.goto("/sources");
  await page.locator("#app-main-content").getByText(name).first().click();
  await expect(page.getByRole("button", { name: "Preview", exact: true })).toBeVisible();
}

for (const theme of ["light", "dark"] as const) {
  for (const viewport of [
    { width: 1280, height: 800 },
    { width: 390, height: 844 },
  ]) {
    test(`HEL-587 newest file, ${theme} at ${viewport.width}px`, async ({ page, request }) => {
      test.setTimeout(150_000);
      await page.setViewportSize(viewport);
      await page.addInitScript((t) => window.localStorage.setItem("helio-theme", t), theme);
      await registerAndLogin(page, request, { ...AUTH, label: `${theme}-${viewport.width}` });
      const userId = await currentUserId(request);
      setUserTierForTest(userId, "owner");
      const suffix = `${theme}-${viewport.width}.png`;

      for (const vendor of VENDORS) {
        const dialog = await openForm(page, vendor.tile);
        const which = dialog.getByRole("combobox", { name: "Of these, read" });
        await expect(which).toHaveCount(0);
        await dialog.getByRole("combobox", { name: "Files to read" }).click();
        await page.getByRole("option", { name: "All files under a prefix" }).click();
        await expect(which).toContainText("All matching files");
        await which.click();
        await page.getByRole("option", { name: "Only the newest file" }).click();
        await dialog.getByLabel("Prefix").fill("exports/");
        const hint = dialog.getByText(vendor.permission);
        await expect(hint).toContainText("Only the newest file under this prefix is read");
        await expect(hint).toContainText("Empty files are skipped");
        await hint.scrollIntoViewIfNeeded();
        await expectNoSidewaysScroll(page);
        await page.screenshot({ path: evidencePath("HEL-587", `form-${vendor.id}-${suffix}`) });
      }

      const newestId = seedSource(userId, "Latest orders", {
        objectKey: "exports/",
        objectMatch: "prefix",
        refreshMode: "newest",
      });
      const singleId = seedSource(userId, "One nested file", { objectKey: "data/nested.json" });
      await page.route(`**/api/sources/${newestId}/preview`, (route) =>
        route.fulfill({
          json: {
            rows: [{ id: "1", total: "19.90" }],
            evaluationErrors: [],
            newestObject: { key: NEWEST_KEY, writtenAt: WRITTEN_AT },
          },
        }),
      );
      await page.route(`**/api/sources/${singleId}/preview`, (route) =>
        route.fulfill({
          json: { rows: [{ id: 1, player: { name: "A", team: "B" } }], evaluationErrors: [] },
        }),
      );

      await page.goto("/sources");
      const main = page.locator("#app-main-content");
      await expect(main.getByText("Latest orders").first()).toBeVisible();
      if (viewport.width > 768) {
        await expect(
          main.getByText("s3://my-bucket/exports/ (newest file under this prefix)").first(),
        ).toBeVisible();
      }
      await page.screenshot({ path: evidencePath("HEL-587", `list-${suffix}`) });

      await openSource(page, "Latest orders");
      await expect(
        page.getByText(/s3:\/\/my-bucket\/exports\/ \(newest file under this prefix\)/).first(),
      ).toBeVisible();
      await page.getByRole("button", { name: "Preview", exact: true }).click();
      const line = page.getByText(new RegExp(`Read ${NEWEST_KEY}, written`));
      await expect(line).toContainText("The next run picks the newest file again.");
      await line.scrollIntoViewIfNeeded();
      await expectNoSidewaysScroll(page);
      await page.screenshot({ path: evidencePath("HEL-587", `preview-newest-${suffix}`) });

      await openSource(page, "One nested file");
      await expect(page.getByText(/The next run picks/)).toHaveCount(0);
      await page.getByRole("button", { name: "Preview", exact: true }).click();
      const cell = page.getByText('{"name":"A","team":"B"}');
      await expect(cell).toBeVisible();
      await cell.scrollIntoViewIfNeeded();
      await expectNoSidewaysScroll(page);
      await page.screenshot({ path: evidencePath("HEL-587", `preview-single-nested-${suffix}`) });
    });
  }
}
