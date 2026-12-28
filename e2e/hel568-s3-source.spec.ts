import { expect, test, type Page } from "@playwright/test";

import { CSRF_HEADER, currentUserId, registerAndLogin } from "./support/auth";
import { setUserTierForTest } from "./support/historySeed";

// HEL-568: the Amazon S3 source, behind the `s3Source` flag, in a real browser against the real backend. The e2e backend
// (scripts/e2e-backend.sh) starts with HELIO_FEATURE_FLAGS=...;s3Source=owner, so the flag is on for the owner tier only.
//   * A free user sees no Amazon S3 tile and /me reports s3Source false.
//   * The same user, set to the owner tier by exact id and reloaded, sees the tile and the form; a create with no keys is refused by the
//     server with the curated 400 (never read with ambient credentials), and nothing is contacted: no S3 or AWS endpoint is ever called.
// To run it in a lane, start the backend with scripts/e2e-backend.sh lane-start (it applies the override; start-servers.sh does not).

const AUTH = { prefix: "hel568", displayName: "HEL-568", domain: "example.test" } as const;

async function openAddSource(page: Page) {
  await page.goto("/sources");
  await page.locator("#app-main-content").getByRole("button", { name: "Add source" }).click();
  await page.getByRole("dialog").waitFor();
  return page.getByRole("radiogroup", { name: "Source type" });
}

test.describe("HEL-568 Amazon S3 source", () => {
  test("a free user sees no tile and /me says off", async ({ page, request }) => {
    test.setTimeout(120_000);
    await registerAndLogin(page, request, { ...AUTH, label: "s3-free", isolate: true });
    const me = (await (await request.get("/api/auth/me")).json()) as {
      features: Record<string, boolean>;
    };
    expect(me.features.s3Source).toBe(false);
    const tiles = await openAddSource(page);
    await expect(tiles.getByRole("radio", { name: "CSV File" })).toBeVisible();
    await expect(tiles.getByRole("radio", { name: "Amazon S3" })).toHaveCount(0);
  });

  test("an owner-tier user sees the tile and form, and a create with no keys gets the curated 400", async ({
    page,
    request,
  }) => {
    test.setTimeout(120_000);
    await registerAndLogin(page, request, { ...AUTH, label: "s3-owner" });
    const userId = await currentUserId(request);
    setUserTierForTest(userId, "owner");
    await page.reload();

    const tiles = await openAddSource(page);
    await tiles.getByRole("radio", { name: "Amazon S3" }).click();
    await expect(page.getByLabel("Bucket")).toBeVisible();
    await expect(page.getByLabel("Secret access key")).toHaveAttribute("type", "password");

    // The form checks the keys before it sends anything; the same refusal comes from the server for a direct call.
    const direct = await request.post("/api/sources", {
      headers: { [CSRF_HEADER]: "1" },
      data: {
        name: "HEL-568 no keys",
        type: "s3",
        config: { bucket: "my-bucket", objectKey: "data/orders.csv", region: "us-east-1" },
      },
    });
    expect(direct.status()).toBe(400);
    const body = (await direct.json()) as { message?: string };
    expect(body.message ?? "").toBe("accessKeyId is required");

    await page.getByLabel("Source name").fill("HEL-568 bucket");
    await page.getByLabel("Bucket").fill("my-bucket");
    await page.getByLabel("Object path").fill("data/orders.csv");
    await page.getByLabel("Region").fill("us-east-1");
    await page.getByRole("button", { name: "Create source" }).click();
    await expect(
      page
        .getByRole("alert")
        .filter({ hasText: /access key/i })
        .first(),
    ).toBeVisible();

    // On a phone every footer label stays on one line inside its button, and no button is pushed out of the dialog.
    const dialog = page.getByRole("dialog");
    // 434 and 440 are just above a 430 px breakpoint, where the labels once wrapped.
    for (const width of [440, 434, 430, 390, 360, 320]) {
      await page.setViewportSize({ width, height: 844 });
      await expectFooterFits(page, width, ["Cancel", "Test connection", "Create source"]);
    }

    // The BigQuery footer shares the wrap rule.
    await page.setViewportSize({ width: 440, height: 844 });
    await dialog.getByRole("radio", { name: "Google BigQuery" }).click();
    await expectFooterFits(page, 440, ["Infer schema", "Test connection", "Create source"]);

    // On desktop a long refusal from the connection test wraps as text: the three buttons stay on one row. The reply is stubbed here,
    // so no S3 or AWS endpoint is contacted.
    await page.route("**/api/sources/test", (route) =>
      route.fulfill({ json: { ok: false, error: LONG_REFUSAL } }),
    );
    await page.setViewportSize({ width: 1440, height: 900 });
    await dialog.getByRole("radio", { name: "Amazon S3" }).click();
    await page.getByLabel("Bucket").fill("my-bucket");
    await page.getByLabel("Object path").fill("data/orders.csv");
    await page.getByLabel("Region").fill("us-east-1");
    await page.getByLabel("Access key ID").fill("AKIAEXAMPLE");
    await page.getByLabel("Secret access key").fill("not-a-real-secret");
    await dialog.getByRole("button", { name: "Test connection", exact: true }).click();
    await expect(dialog.getByText(LONG_REFUSAL)).toBeVisible();
    const names = ["Cancel", "Test connection", "Create source"];
    await expectFooterFits(page, 1440, names);
    const tops: number[] = [];
    for (const name of names) {
      tops.push((await dialog.getByRole("button", { name, exact: true }).boundingBox())!.y);
    }
    expect(Math.max(...tops) - Math.min(...tops), `button tops ${tops.join(", ")}`).toBeLessThan(2);
  });
});

const LONG_REFUSAL =
  "S3 refused access to this object: check the access key's permission to read it, and the secret and the region";

async function expectFooterFits(page: Page, width: number, names: string[]) {
  const dialog = page.getByRole("dialog");
  const frame = (await dialog.boundingBox())!;
  for (const name of names) {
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
