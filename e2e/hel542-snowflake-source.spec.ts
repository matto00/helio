import { expect, test, type Page } from "@playwright/test";

import { CSRF_HEADER, currentUserId, registerAndLogin } from "./support/auth";
import { setUserTierForTest } from "./support/historySeed";

// HEL-542: the Snowflake source, behind the `snowflakeSource` flag, in a real browser against the real backend. The e2e backend
// (scripts/e2e-backend.sh) starts with HELIO_FEATURE_FLAGS=...;snowflakeSource=owner, so the flag is on for the owner tier only.
// Every request here is one the server answers before it would contact Snowflake (a missing field, a bad account, a text that is no key):
// nothing is ever sent to Snowflake.
// To run it in a lane, start the backend with scripts/e2e-backend.sh lane-start (it applies the override; start-servers.sh does not).

const AUTH = { prefix: "hel542", displayName: "HEL-542", domain: "example.test" } as const;
const NOT_A_KEY = "this is not a key";

async function openAddSource(page: Page) {
  await page.goto("/sources");
  await page.locator("#app-main-content").getByRole("button", { name: "Add source" }).click();
  await page.getByRole("dialog").waitFor();
  return page.getByRole("radiogroup", { name: "Source type" });
}

test.describe("HEL-542 Snowflake source", () => {
  test("a free user sees no tile and /me says off", async ({ page, request }) => {
    test.setTimeout(120_000);
    await registerAndLogin(page, request, { ...AUTH, label: "sf-free", isolate: true });
    const me = (await (await request.get("/api/auth/me")).json()) as {
      features: Record<string, boolean>;
    };
    expect(me.features.snowflakeSource).toBe(false);
    const tiles = await openAddSource(page);
    await expect(tiles.getByRole("radio", { name: "CSV File" })).toBeVisible();
    await expect(tiles.getByRole("radio", { name: "Snowflake" })).toHaveCount(0);
  });

  test("an owner-tier user sees the form and the cost note, and bad input gets the curated 400", async ({
    page,
    request,
  }) => {
    test.setTimeout(120_000);
    await registerAndLogin(page, request, { ...AUTH, label: "sf-owner" });
    setUserTierForTest(await currentUserId(request), "owner");
    await page.reload();

    const tiles = await openAddSource(page);
    await tiles.getByRole("radio", { name: "Snowflake" }).click();
    await expect(page.getByLabel("Account identifier")).toBeVisible();
    await expect(
      page.getByText("Testing the connection does not start a warehouse."),
    ).toBeVisible();

    const config = { account: "myorg-account1", user: "svc", warehouse: "WH", role: "R" };
    for (const [body, message] of [
      [{ ...config, query: "SELECT 1" }, "privateKey is required"],
      [
        { ...config, account: "evil.com/", query: "SELECT 1", privateKey: NOT_A_KEY },
        "Invalid account",
      ],
    ] as const) {
      const refused = await request.post("/api/sources", {
        headers: { [CSRF_HEADER]: "1" },
        data: { name: "HEL-542 refused", type: "snowflake", config: body },
      });
      expect(refused.status()).toBe(400);
      expect(((await refused.json()) as { message?: string }).message ?? "").toContain(message);
    }

    await page.getByLabel("Source name").fill("HEL-542 warehouse");
    await page.getByLabel("Account identifier").fill(config.account);
    await page.getByLabel("User", { exact: true }).fill(config.user);
    await page.getByLabel("Private key", { exact: true }).fill(NOT_A_KEY);
    await page.getByLabel("Warehouse", { exact: true }).fill(config.warehouse);
    await page.getByLabel("Role", { exact: true }).fill(config.role);
    await page.getByLabel("Query", { exact: true }).fill("SELECT 1");
    await page.getByRole("button", { name: "Create source" }).click();
    await expect(
      page.getByRole("alert").filter({ hasText: "not an unencrypted PKCS#8 PEM key" }),
    ).toBeVisible();
    await expect(page.getByLabel("Private key", { exact: true })).toHaveValue("");

    // Four footer actions, from a phone up to the desktop modal: each label on one line, no button outside the dialog.
    for (const width of [1440, 600, 520, 480, 390, 320]) {
      await page.setViewportSize({ width, height: 844 });
      await expectFooterFits(page, width);
    }
  });
});

const ACTIONS = ["Cancel", "Infer schema", "Test connection", "Create source"];

async function expectFooterFits(page: Page, width: number) {
  const dialog = page.getByRole("dialog");
  const frame = (await dialog.boundingBox())!;
  for (const name of ACTIONS) {
    const button = dialog.getByRole("button", { name, exact: true });
    const label = await button.evaluate((el) => {
      const range = document.createRange();
      range.selectNodeContents(el);
      return range.getBoundingClientRect().height;
    });
    const box = (await button.boundingBox())!;
    // Soft, so one run names every width and button that does not fit.
    expect.soft(label, `${name} label height at ${width}px`).toBeLessThan(box.height);
    expect.soft(box.x, `${name} left edge at ${width}px`).toBeGreaterThanOrEqual(frame.x);
    expect
      .soft(box.x + box.width, `${name} right edge at ${width}px`)
      .toBeLessThanOrEqual(frame.x + frame.width);
  }
}
