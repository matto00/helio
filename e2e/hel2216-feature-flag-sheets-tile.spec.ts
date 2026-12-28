import { expect, test } from "@playwright/test";

import { currentUserId, registerAndLogin } from "./support/auth";
import { setUserTierForTest } from "./support/historySeed";

// HEL-2216 D9: the Google Sheets flag in a real browser, against the real backend. The e2e backend (scripts/e2e-backend.sh) starts with
// HELIO_FEATURE_FLAGS=googleSheets=owner, so Sheets is on for the owner tier only and this spec is "on for one group only" end to end.
//   * A free user opens Add source: no Google Sheets tile, both at first paint (the fallback list) and after the server's brand list loads.
//   * The same user, set to the owner tier by exact id (support/historySeed.ts) and reloaded so /me and the brand list are fetched again,
//     sees the tile. That step can only pass if `Main` handed the override-bearing resolver to ApiRoutes, the assemblers and the brand route.
//
// To run it in a lane (start-servers.sh gives the backend NO override, so Sheets is off there and the owner step fails): stop the lane
// servers with scripts/concertino/stop-servers.sh, then start the backend with
//   DEV_PORT=<dev> BACKEND_PORT=<backend> DATABASE_URL=<lane jdbc url> DB_USER=$USER scripts/e2e-backend.sh lane-start
// which applies the override itself (docs/feature-flags.md, "Running the Sheets e2e specs in a lane").

const AUTH = {
  prefix: "hel2216",
  displayName: "HEL-2216",
  domain: "example.test",
  isolate: true,
} as const;

async function openAddSource(page: import("@playwright/test").Page) {
  await page.goto("/sources");
  await page.locator("#app-main-content").getByRole("button", { name: "Add source" }).click();
  await page.getByRole("dialog").waitFor();
  return page.getByRole("radiogroup", { name: "Source type" });
}

test.describe("HEL-2216 Google Sheets feature flag", () => {
  test("a free user sees no Google Sheets tile; an owner-tier user sees it after a reload", async ({
    page,
    request,
  }) => {
    test.setTimeout(120_000);
    await registerAndLogin(page, request, { ...AUTH, label: "tile" });
    const userId = await currentUserId(request);

    // Free: the tile is absent at first paint and after the brand list has loaded.
    const brandList = page.waitForResponse(
      (r) => new URL(r.url()).pathname === "/api/connector-brands",
    );
    const tiles = await openAddSource(page);
    await expect(tiles.getByRole("radio", { name: "Google Sheets" })).toHaveCount(0);
    expect((await brandList).status()).toBe(200);
    await expect(tiles.getByRole("radio", { name: "CSV File" })).toBeVisible();
    await expect(tiles.getByRole("radio", { name: "Google Sheets" })).toHaveCount(0);

    // The signed-in user answers the flag itself: googleSheets false for a free user.
    const meFree = (await (await request.get("/api/auth/me")).json()) as {
      features: Record<string, boolean>;
    };
    expect(meFree.features).toEqual({
      googleSheets: false,
      gcsSource: false,
      bigquerySource: false,
      s3Source: false,
      webhookSource: false,
      twitchSource: false,
      snowflakeSource: false,
    });

    // Owner tier, then a reload: /me and the brand list are fetched again with the new tier.
    console.log(
      `[HEL-2216 e2e] created user ${userId}; tier set for ${setUserTierForTest(userId, "owner")}`,
    );
    const meOwner = (await (await request.get("/api/auth/me")).json()) as {
      features: Record<string, boolean>;
    };
    expect(meOwner.features).toEqual({
      googleSheets: true,
      gcsSource: true,
      bigquerySource: true,
      s3Source: true,
      webhookSource: true,
      twitchSource: true,
      snowflakeSource: true,
    });
    await page.reload();
    await page.locator("#app-main-content").getByRole("button", { name: "Add source" }).click();
    await page.getByRole("dialog").waitFor();
    await expect(
      page
        .getByRole("radiogroup", { name: "Source type" })
        .getByRole("radio", { name: "Google Sheets" }),
    ).toBeVisible();
  });
});
