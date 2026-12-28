import { expect, test, type Page } from "@playwright/test";

import { CSRF_HEADER, currentUserId, registerAndLogin } from "./support/auth";
import { contrast, parseCssColor } from "./support/hel2029-backgrounds";
import { registerSheetsOwner } from "./support/hel514Sheets";
import { setUserTierForTest } from "./support/historySeed";

// HEL-2252: the BigQuery source is behind the `bigquerySource` flag, on for the owner tier only on the e2e backend (scripts/e2e-backend.sh),
// so the form tests register an owner-tier user (`registerSheetsOwner` sets exactly that new user's tier). A lane starts the backend with
// `scripts/e2e-backend.sh lane-start` (docs/feature-flags.md).

// HEL-527: the BigQuery tile shows its form, and a malformed service-account key is refused by the real backend
// with a 400 that does not echo what was pasted. LIMIT (HEL-2200): CI cannot reach Google, so no real BigQuery read
// is exercised here; the read path is covered by the backend stub specs and a real-project run is tracked separately.
const AUTH = {
  prefix: "hel527",
  displayName: "HEL-527",
  domain: "example.test",
  isolate: true,
} as const;
const BAD_KEY = '{"marker":"hel527-do-not-echo","type":"not_a_service_account"}';

async function openBigQuery(page: Page): Promise<void> {
  await page.goto("/sources");
  await page.locator("#app-main-content").getByRole("button", { name: "Add source" }).click();
  await page.getByRole("dialog").waitFor();
  await page.getByRole("radio", { name: "Google BigQuery" }).click();
}

// The selected read-mode option sits on the Add source modal (`--app-surface-strong`). The shared indicator paints
// `--app-surface-raised`, which is 1.00:1 (light) and 1.04:1 (dark) there; DESIGN.md section 3 (HEL-866) gives the selected
// state `--app-surface-soft` (about 1.18:1 and 1.17:1). 1.1 separates the two with margin, as in the HEL-2029 spec.
const MIN_INDICATOR_RATIO = 1.1;
const FILE_KEY = '{"marker":"hel527-file","type":"not_a_service_account"}';

test.describe("HEL-527 BigQuery source form", () => {
  for (const theme of ["light", "dark"] as const) {
    test(`the selected read mode is visible on the modal: ${theme}`, async ({ page, request }) => {
      test.setTimeout(120_000);
      await page.addInitScript((t) => window.localStorage.setItem("helio-theme", t), theme);
      await registerSheetsOwner(page, request, { ...AUTH, label: `indicator-${theme}` });
      await openBigQuery(page);
      const group = page.getByRole("radiogroup", { name: "BigQuery read mode" });
      await expect(group).toBeVisible();
      const colors = await group.evaluate((el) => {
        const paint = (e: Element) => getComputedStyle(e).backgroundColor;
        const transparent = (v: string) => v === "rgba(0, 0, 0, 0)" || v === "transparent";
        let behind: Element | null = el;
        while (behind !== null && transparent(paint(behind))) behind = behind.parentElement;
        const indicator = el.querySelector(".ui-segmented__indicator") as HTMLElement;
        return { indicator: paint(indicator), backdrop: behind === null ? "none" : paint(behind) };
      });
      const ratio = contrast(parseCssColor(colors.indicator), parseCssColor(colors.backdrop));
      console.log(`HEL527-INDICATOR ${JSON.stringify({ theme, ...colors, ratio })}`);
      expect(ratio, "the selected option against the modal behind it").toBeGreaterThanOrEqual(
        MIN_INDICATOR_RATIO,
      );
    });
  }

  // The create call is stubbed to fail (CI cannot reach Google, so no source can really be created). This proves the input's
  // value and files are empty after a settled save in a real browser; it does not prove that choosing the same file again
  // fires `change` by itself, because setInputFiles fires `change` whether or not the input was reset.
  test("a failed save empties the key and the file input", async ({ page, request }) => {
    test.setTimeout(120_000);
    await registerSheetsOwner(page, request, { ...AUTH, label: "failsave" });
    await page.route("**/api/sources/infer", (route) =>
      route.fulfill({
        status: 200,
        contentType: "application/json",
        body: JSON.stringify({ fields: [{ name: "id", dataType: "integer", nullable: false }] }),
      }),
    );
    await page.route("**/api/sources", (route) =>
      route.request().method() === "POST"
        ? route.fulfill({
            status: 400,
            contentType: "application/json",
            body: JSON.stringify({ error: "refused" }),
          })
        : route.continue(),
    );
    await openBigQuery(page);
    const file = { name: "key.json", mimeType: "application/json", buffer: Buffer.from(FILE_KEY) };
    const fileInput = page.getByLabel("Service account key file");
    const keyBox = page.getByLabel("Service account key (JSON)");
    await fileInput.setInputFiles(file);
    await expect(keyBox).toHaveValue(FILE_KEY);
    await page.getByLabel("Project ID").fill("my-project");
    await page.getByLabel("Dataset").fill("d");
    await page.getByLabel("Table").fill("t");
    await page.getByRole("button", { name: "Infer schema" }).click();
    await page.getByRole("button", { name: "Create source" }).click();
    await expect(keyBox).toHaveValue("");
    expect(
      await fileInput.evaluate((el: HTMLInputElement) => [el.value, el.files?.length]),
    ).toEqual(["", 0]);
    await fileInput.setInputFiles(file);
    await expect(keyBox).toHaveValue(FILE_KEY);
  });

  test("the BigQuery tile shows the BigQuery form with no Preview schema step", async ({
    page,
    request,
  }) => {
    test.setTimeout(120_000);
    await registerSheetsOwner(page, request, { ...AUTH, label: "form" });
    await openBigQuery(page);
    await expect(page.getByLabel("Project ID")).toBeVisible();
    await expect(page.getByLabel("Service account key (JSON)")).toBeVisible();
    await expect(page.getByRole("button", { name: "Infer schema" })).toBeVisible();
    await expect(page.getByRole("button", { name: "Preview schema" })).toHaveCount(0);
    await expect(page.getByRole("radio", { name: "A table" })).toBeChecked();
    await page.getByRole("radio", { name: "A query" }).click();
    await expect(page.getByRole("radio", { name: "A query" })).toBeChecked();
    await expect(page.getByRole("radio", { name: "A table" })).not.toBeChecked();
    await expect(page.getByLabel("Query", { exact: true })).toBeVisible();
  });

  test("a free user sees no BigQuery tile and cannot create; an owner-tier user sees the tile", async ({
    page,
    request,
  }) => {
    test.setTimeout(120_000);
    await registerAndLogin(page, request, { ...AUTH, label: "flag" });
    const userId = await currentUserId(request);
    const openTiles = async () => {
      await page.locator("#app-main-content").getByRole("button", { name: "Add source" }).click();
      await page.getByRole("dialog").waitFor();
      return page.getByRole("radiogroup", { name: "Source type" });
    };

    const brandList = page.waitForResponse(
      (r) => new URL(r.url()).pathname === "/api/connector-brands",
    );
    await page.goto("/sources");
    const tiles = await openTiles();
    expect((await brandList).status()).toBe(200);
    await expect(tiles.getByRole("radio", { name: "CSV File" })).toBeVisible();
    await expect(tiles.getByRole("radio", { name: "Google BigQuery" })).toHaveCount(0);

    // The refusal is the flag's, before the key is parsed: nothing is stored and nothing reaches Google.
    const refused = await request.post("/api/sources", {
      headers: { [CSRF_HEADER]: "1" },
      data: {
        name: "hel527 refused",
        type: "bigquery",
        config: { projectId: "my-project", query: "SELECT 1", serviceAccountKey: BAD_KEY },
      },
    });
    expect(refused.status()).toBe(403);
    expect(((await refused.json()) as { code: string }).code).toBe("FEATURE_OFF");

    setUserTierForTest(userId, "owner");
    await page.reload();
    const ownerTiles = await openTiles();
    await expect(ownerTiles.getByRole("radio", { name: "Google BigQuery" })).toBeVisible();
  });

  test("a malformed key gets a 400 that does not echo it", async ({ page, request }) => {
    test.setTimeout(120_000);
    await registerSheetsOwner(page, request, { ...AUTH, label: "badkey" });
    await openBigQuery(page);
    await page.getByLabel("Project ID").fill("my-project");
    await page.getByLabel("Service account key (JSON)").fill(BAD_KEY);
    await page.getByLabel("Dataset").fill("d");
    await page.getByLabel("Table").fill("t");
    const [response] = await Promise.all([
      page.waitForResponse((r) => r.url().includes("/api/sources/infer")),
      page.getByRole("button", { name: "Infer schema" }).click(),
    ]);
    expect(response.status()).toBe(400);
    expect(await response.text()).not.toContain("hel527-do-not-echo");
    const alert = page.locator("p.add-source-modal__error");
    await expect(alert).toBeVisible();
    expect(await alert.innerText()).not.toContain("hel527-do-not-echo");
  });
});
