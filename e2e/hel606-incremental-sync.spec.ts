import { expect, test, type Locator, type Page, type PlaywrightWorkerArgs } from "@playwright/test";

import { CSRF_HEADER, currentUserId, registerAndLogin } from "./support/auth";
import { evidencePath } from "./support/evidencePath";
import { setUserTierForTest } from "./support/historySeed";

// HEL-606: a webhook source that adds each delivery's rows, in a real browser against the real backend, behind the same `webhookSource`
// flag as HEL-604 (on for the owner tier in the e2e backend). To run it in a lane, start the backend with scripts/e2e-backend.sh
// lane-start, which applies the flag override.

const AUTH = { prefix: "hel606", displayName: "HEL-606", domain: "example.test" } as const;

type Playwright = PlaywrightWorkerArgs["playwright"];

/** One delivery from outside: a fresh request context, so no cookie and no CSRF header can help it. */
async function deliver(playwright: Playwright, url: string, token: string, rows: unknown[]) {
  const outside = await playwright.request.newContext();
  try {
    const res = await outside.post(url, {
      headers: { Authorization: `Bearer ${token}`, "Content-Type": "application/json" },
      data: JSON.stringify(rows),
    });
    expect(res.status()).toBe(200);
  } finally {
    await outside.dispose();
  }
}

const section = (page: Page) => page.getByRole("region", { name: "Incoming webhook" });
const storedRows = (page: Page) => page.getByRole("group", { name: "Stored rows" });
const skus = (from: number, to: number) =>
  Array.from({ length: to - from + 1 }, (_, i) => ({ sku: `S-${from + i}`, qty: 1 }));

test.describe("HEL-606 incremental webhook source", () => {
  test("create adding rows, two deliveries, newest rows in preview, switch with a warning", async ({
    page,
    request,
    playwright,
  }) => {
    test.setTimeout(150_000);
    await registerAndLogin(page, request, { ...AUTH, label: "inc-flow", isolate: true });
    setUserTierForTest(await currentUserId(request), "owner");

    await page.goto("/sources");
    await page.locator("#app-main-content").getByRole("button", { name: "Add source" }).click();
    const dialog = page.getByRole("dialog");
    await dialog.getByRole("radio", { name: "Incoming webhook" }).click();
    await dialog.getByLabel("Source name").fill("HEL-606 events");
    await expect(dialog.getByRole("radio", { name: "Replace all rows" })).toBeChecked();
    await dialog.getByRole("radio", { name: "Add to the existing rows" }).click();
    await expect(dialog.getByText(/its rows are added twice/)).toBeVisible();
    await dialog.getByRole("button", { name: "Create source" }).click();
    await expect(page.getByRole("dialog")).toHaveCount(0);
    await page
      .locator("#app-main-content")
      .getByRole("link", { name: "HEL-606 events", exact: true })
      .click();

    await expect(storedRows(page)).toContainText("Adds to the existing rows");
    await expect(storedRows(page)).toContainText("Rows stored: 0");
    const url = (await page.getByTestId("webhook-url").textContent())!;
    await page.getByRole("button", { name: "Create token" }).click();
    const token = await page.getByRole("textbox", { name: "New ingest token" }).inputValue();

    await deliver(playwright, url, token, skus(1, 12));
    await deliver(playwright, url, token, skus(13, 13));
    // The page has been open since before the deliveries and still says 0: a switch reads the count again, and asks.
    await expect(storedRows(page)).toContainText("Rows stored: 0");
    await page.getByRole("button", { name: "Replace all rows instead" }).click();
    await expect(storedRows(page)).toContainText("The 13 stored rows stay");
    await page.getByRole("button", { name: "Cancel change of sync mode" }).click();
    await page.reload();
    await expect(storedRows(page)).toContainText("Rows stored: 13");
    await page.getByRole("button", { name: "Preview" }).click();
    await expect(page.getByRole("cell", { name: "S-13", exact: true })).toBeVisible();
    await expect(page.getByRole("cell", { name: "S-4", exact: true })).toBeVisible();
    await expect(page.getByRole("cell", { name: "S-3", exact: true })).toHaveCount(0);

    await page.getByRole("button", { name: "Replace all rows instead" }).click();
    await expect(storedRows(page)).toContainText(
      "The 13 stored rows stay until the next delivery, which removes them all.",
    );
    await page.getByRole("button", { name: "Confirm change of sync mode" }).click();
    await expect(storedRows(page)).toContainText("Replaces all rows");
    await expect(section(page)).toContainText("each delivery replaces all of them");
    await expect(
      page.getByRole("button", { name: "Add to the existing rows instead" }),
    ).toBeFocused();
    await expect(storedRows(page)).toContainText("Rows stored: 13");

    await deliver(playwright, url, token, skus(20, 21));
    await page.reload();
    await expect(storedRows(page)).toContainText("Rows stored: 2");
  });

  test("the form, the stored rows and the warning fit a desktop and a phone in both themes", async ({
    page,
    request,
    playwright,
  }) => {
    test.setTimeout(150_000);
    await registerAndLogin(page, request, { ...AUTH, label: "inc-layout" });
    setUserTierForTest(await currentUserId(request), "owner");
    const headers = { [CSRF_HEADER]: "1" };
    const created = await request.post("/api/sources", {
      headers,
      data: { name: "HEL-606 layout", type: "webhook", config: { syncMode: "incremental" } },
    });
    expect(created.status()).toBe(201);
    const id = ((await created.json()) as { source: { id: string } }).source.id;
    const minted = await request.post(`/api/data-sources/${id}/ingest-token`, { headers });
    expect(minted.status()).toBe(201);
    const { token } = (await minted.json()) as { token: string };
    const url = `${new URL(minted.url()).origin}/api/ingest/webhook/${id}`;
    await deliver(playwright, url, token, skus(1, 10_000));
    await deliver(playwright, url, token, skus(10_001, 10_005));

    for (const theme of ["light", "dark"] as const) {
      for (const [width, height] of [
        [1280, 900],
        [390, 844],
      ]) {
        const tag = `${theme}-${width}`;
        await page.setViewportSize({ width, height });
        await page.evaluate((t) => window.localStorage.setItem("helio-theme", t), theme);
        await page.goto(`/sources/${id}`);
        await expect(page.locator("html")).toHaveAttribute("data-theme", theme);
        await expect(storedRows(page)).toContainText("5 older rows have been dropped");
        await shot(section(page), `stored-${tag}`);
        await page.getByRole("button", { name: "Replace all rows instead" }).click();
        // The count is read back first: the confirmation is what is pictured and measured.
        await expect(
          page.getByRole("button", { name: "Confirm change of sync mode" }),
        ).toBeVisible();
        await shot(section(page), `confirm-${tag}`);
        await expectNoSidewaysScroll(page, width, tag);
        await page.getByRole("button", { name: "Cancel change of sync mode" }).click();

        await page.goto("/sources");
        await page.locator("#app-main-content").getByRole("button", { name: "Add source" }).click();
        const dialog = page.getByRole("dialog");
        await dialog.getByRole("radio", { name: "Incoming webhook" }).click();
        await dialog.getByRole("radio", { name: "Add to the existing rows" }).click();
        await expect(dialog.getByText(/its rows are added twice/)).toBeVisible();
        await shot(dialog, `form-${tag}`);
        // Both mode buttons stay inside the form: a label that does not fit wraps rather than spilling out of the dialog.
        const form = (await dialog.locator(".webhook-source-form").boundingBox())!;
        for (const option of ["Replace all rows", "Add to the existing rows"]) {
          const box = (await dialog.getByRole("radio", { name: option }).boundingBox())!;
          expect(box.x + box.width, `${option} at ${tag}`).toBeLessThanOrEqual(
            form.x + form.width + 0.5,
          );
        }
        await page.keyboard.press("Escape");
      }
    }
  });
});

/** Evidence screenshot under the gitignored e2e-evidence/HEL-606. Opt-in (HEL606_SHOT), so CI does not pay for it. */
async function shot(target: Locator, name: string) {
  if (!process.env.HEL606_SHOT) return;
  await target.screenshot({ path: evidencePath("HEL-606", `${name}.png`) });
}

async function expectNoSidewaysScroll(page: Page, width: number, tag: string) {
  const doc = await page.evaluate(() => document.documentElement.scrollWidth);
  expect(doc, `document width at ${tag}`).toBeLessThanOrEqual(width);
}
