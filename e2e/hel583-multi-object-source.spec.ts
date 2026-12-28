import { randomUUID } from "node:crypto";

import { expect, test, type Page } from "@playwright/test";

import { currentUserId, registerAndLogin } from "./support/auth";
import { psql } from "./support/db.cjs";
import { evidencePath } from "./support/evidencePath";
import { setUserTierForTest } from "./support/historySeed";

// HEL-583: the "Files to read" choice of the Cloud Storage and S3 forms, and how a prefix or pattern source reads in the sources list and
// detail header, at desktop and 390 px in both themes, against the real backend (both flags on for the owner tier only; start it with
// scripts/e2e-backend.sh lane-start). No storage endpoint is contacted: nothing is submitted, and the listed sources are seeded rows that
// are never read.

const AUTH = {
  prefix: "hel583",
  displayName: "HEL-583",
  domain: "example.test",
  isolate: true,
} as const;

const VENDORS = [
  { tile: "Google Cloud Storage", id: "gcs", permission: "storage.objects.list" },
  { tile: "Amazon S3", id: "s3", permission: "s3:ListBucket" },
] as const;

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

function seedSource(
  userId: string,
  type: "gcs" | "s3",
  name: string,
  objectKey: string,
  objectMatch: "prefix" | "glob",
) {
  const config = JSON.stringify({
    bucket: "my-bucket",
    objectKey,
    objectMatch,
    region: "us-east-1",
    credentialId: "none",
    clientEmail: "sa@example.test",
  });
  psql(
    `INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at)
     VALUES ('${randomUUID()}', '${name}', '${type}', '${config}', '${userId}', now(), now());`,
    { label: "hel583", anchorUserId: userId },
  );
}

for (const theme of ["light", "dark"] as const) {
  for (const viewport of [
    { width: 1280, height: 800 },
    { width: 390, height: 844 },
  ]) {
    test(`HEL-583 files to read, ${theme} at ${viewport.width}px`, async ({ page, request }) => {
      test.setTimeout(150_000);
      await page.setViewportSize(viewport);
      await page.addInitScript((t) => window.localStorage.setItem("helio-theme", t), theme);
      await registerAndLogin(page, request, { ...AUTH, label: `${theme}-${viewport.width}` });
      const userId = await currentUserId(request);
      setUserTierForTest(userId, "owner");
      const suffix = `${theme}-${viewport.width}.png`;

      for (const vendor of VENDORS) {
        const dialog = await openForm(page, vendor.tile);
        const files = dialog.getByRole("combobox", { name: "Files to read" });
        await expect(files).toContainText("One file");
        await expect(dialog.getByLabel("Object path")).toBeVisible();
        await expect(dialog.getByText(vendor.permission)).toHaveCount(0);

        await files.click();
        await page.getByRole("option", { name: "All files under a prefix" }).click();
        await expect(dialog.getByLabel("Prefix")).toBeVisible();
        await expect(dialog.getByText(vendor.permission)).toBeVisible();
        await files.click();
        await page.getByRole("option", { name: "Files matching a pattern" }).click();
        await dialog.getByLabel("Pattern").fill("exports/**.csv");
        const hint = dialog.getByText(vendor.permission);
        await expect(hint).toContainText("** across folders");
        await hint.scrollIntoViewIfNeeded();
        await expectNoSidewaysScroll(page);
        await page.screenshot({ path: evidencePath("HEL-583", `form-${vendor.id}-${suffix}`) });
      }

      seedSource(userId, "gcs", "Daily exports", "exports/", "prefix");
      seedSource(userId, "s3", "Shard files", "shards/*.csv", "glob");
      await page.goto("/sources");
      const main = page.locator("#app-main-content");
      await expect(main.getByText("Daily exports").first()).toBeVisible();
      await page.screenshot({ path: evidencePath("HEL-583", `list-${suffix}`) });
      if (viewport.width > 768) {
        await expect(
          main.getByText("gs://my-bucket/exports/ (all files under this prefix)").first(),
        ).toBeVisible();
        await expect(main.getByText("s3://my-bucket/shards/*.csv (pattern)").first()).toBeVisible();
      }
      await main.getByText("Daily exports").first().click();
      await expect(
        page
          .getByText(
            /gs:\/\/my-bucket\/exports\/ \(all files under this prefix\) · Service account/,
          )
          .first(),
      ).toBeVisible();
      await page.screenshot({ path: evidencePath("HEL-583", `detail-${suffix}`) });
      await expectNoSidewaysScroll(page);
    });
  }
}
