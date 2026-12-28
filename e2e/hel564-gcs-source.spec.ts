import { expect, test, type Page } from "@playwright/test";

import { currentUserId, registerAndLogin } from "./support/auth";
import { setUserTierForTest } from "./support/historySeed";

// HEL-564: the Google Cloud Storage source, behind the `gcsSource` flag, in a real browser against the real backend. The e2e backend
// (scripts/e2e-backend.sh) starts with HELIO_FEATURE_FLAGS=...;gcsSource=owner, so the flag is on for the owner tier only.
//   * A free user sees no Cloud Storage tile.
//   * The same user, set to the owner tier by exact id and reloaded, sees the tile and the form; a malformed key is refused by the server
//     with a curated message, and nothing about the key is echoed back. No Google endpoint is contacted: the key is refused before any read.
// To run it in a lane, start the backend with scripts/e2e-backend.sh lane-start (it applies the override; start-servers.sh does not).

const AUTH = {
  prefix: "hel564",
  displayName: "HEL-564",
  domain: "example.test",
  isolate: true,
} as const;

async function openAddSource(page: Page) {
  await page.goto("/sources");
  await page.locator("#app-main-content").getByRole("button", { name: "Add source" }).click();
  await page.getByRole("dialog").waitFor();
  return page.getByRole("radiogroup", { name: "Source type" });
}

test.describe("HEL-564 Google Cloud Storage source", () => {
  test("a free user sees no tile; an owner-tier user can open the form and gets a curated refusal for a bad key", async ({
    page,
    request,
  }) => {
    test.setTimeout(120_000);
    await registerAndLogin(page, request, { ...AUTH, label: "gcs" });
    const userId = await currentUserId(request);

    const tiles = await openAddSource(page);
    await expect(tiles.getByRole("radio", { name: "CSV File" })).toBeVisible();
    await expect(tiles.getByRole("radio", { name: "Google Cloud Storage" })).toHaveCount(0);

    setUserTierForTest(userId, "owner");
    await page.reload();
    const ownerTiles = await openAddSource(page);
    await ownerTiles.getByRole("radio", { name: "Google Cloud Storage" }).click();

    await page.getByLabel("Source name").fill("HEL-564 bucket");
    await page.getByLabel("Bucket").fill("my-bucket");
    await page.getByLabel("Object path").fill("data/orders.csv");
    await page.getByLabel("Service account key (JSON)").fill("{not a key");
    await page.getByRole("button", { name: "Create source" }).click();

    await expect(page.getByRole("alert").filter({ hasText: /key/i }).first()).toBeVisible();
    await expect(page.getByLabel("Service account key (JSON)")).toHaveValue("");
  });
});
