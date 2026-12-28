import { expect, test } from "@playwright/test";

import { registerAndLogin } from "./support/auth";
import {
  fulfilSamples,
  record,
  seedBigQuerySource,
  seedPipeline,
  walk,
  walkOffersUnderPills,
} from "./support/hel2288";

// HEL-2288: a source that is billed per read is not read until the user asks. A flow across pages with real storage, timing
// and layout, against the Vite dev server (React StrictMode on) and the real backend; only the sample endpoint is answered
// by the test. That a pipeline without a billed source sends what it sent before is counted in jest
// (`PipelineDetailPage.billedSource.test.tsx`).

const AUTH = { prefix: "hel2288", displayName: "HEL-2288", domain: "example.test" } as const;

test.describe("HEL-2288 samples of billed sources load on request", () => {
  test.use({ viewport: { width: 1280, height: 800 }, actionTimeout: 15_000 });
  test.describe.configure({ timeout: 180_000 });

  test("a BigQuery pipeline is opened and edited without a read, then loaded once", async ({
    page,
    request,
  }) => {
    await registerAndLogin(page, request, { ...AUTH, label: "billed" });
    const pipelineId = await seedPipeline(page, await seedBigQuerySource(page, "hel2288-events"));
    await fulfilSamples(page);
    const requests = record(page);

    await walk(page, pipelineId, requests);
    console.log(`HEL2288-COUNT billed ${JSON.stringify(requests.counts(), null, 1)}`);

    expect.soft(requests.sampleRequests(), "sample requests before the button").toEqual([]);
    expect(requests.unlisted(), "requests outside the shared `sent` list").toEqual([]);

    await page.getByRole("button", { name: "Read a sample of hel2288-events" }).first().click();
    // One loaded sample feeds the source card, every step's rows, the live Output and the Output editor.
    await expect(page.getByText(/^sample · 5 rows · fetched/)).toBeVisible();
    const rows = page.getByRole("region", { name: /^Rows after step/ });
    await expect(rows.getByRole("cell", { name: "row-4" })).toBeVisible();
    await expect(
      page.getByRole("region", { name: "Live Output" }).getByRole("cell", { name: "row-4" }),
    ).toBeVisible();

    await page.getByRole("button", { name: /^Step 2:/ }).click();
    await expect(rows.getByRole("cell", { name: "row-4" })).toBeVisible();
    await page.getByRole("button", { name: /^Step 1:/ }).click();
    // Both steps' editors have this input: wait for step 1's, or the value can land in step 2's.
    await expect(page.getByRole("heading", { name: /^Step 1 / })).toBeVisible();
    await page.locator("#limit-count-input").fill("2");
    await expect(rows.getByRole("cell", { name: "row-1" })).toBeVisible();
    await expect(rows.getByRole("cell", { name: "row-4" })).toBeHidden();
    await page.getByRole("button", { name: "Discard" }).click();
    await expect(rows.getByRole("cell", { name: "row-4" })).toBeVisible();

    await page.getByRole("button", { name: "Open shown output" }).click();
    const editor = page.getByRole("dialog");
    await expect(editor.getByRole("cell", { name: "row-4" })).toBeVisible();
    await editor.getByRole("button", { name: "Cancel" }).click();
    await requests.settle();

    expect(requests.sampleRequests()).toEqual(["GET /api/data-sources/:id/sample?load=true"]);
    expect(requests.unlisted()).toEqual([]);
  });

  // Real layout: at 390 the offer has least room, so that is where a long source name would widen it.
  test("at 390: the offer fits, never lies under a run pill, and one press shows the rows", async ({
    page,
    request,
  }) => {
    await page.setViewportSize({ width: 390, height: 844 });
    await registerAndLogin(page, request, { ...AUTH, label: "narrow" });
    // One long word, so a text that does not wrap would widen its box.
    const name = `hel2288_${"warehouse_production_events_".repeat(3)}backfill`;
    const pipelineId = await seedPipeline(page, await seedBigQuerySource(page, name));
    await fulfilSamples(page);
    const requests = record(page);
    await page.goto(`/pipelines/${pipelineId}`);
    await page.getByRole("tab", { name: "Preview" }).click();

    const rows = page.getByRole("region", { name: /^Rows after step/ });
    const button = rows.getByRole("button", { name: `Read a sample of ${name}` });
    await expect(button).toBeVisible();
    const overflow = await rows
      .locator(".sample-not-loaded")
      .evaluate((el) => el.scrollWidth - el.clientWidth);
    expect(overflow).toBeLessThanOrEqual(0);
    const description = await rows
      .locator(".ui-empty-state__description")
      .evaluate((el) => el.scrollWidth - el.clientWidth);
    expect(description).toBeLessThanOrEqual(0);

    // HEL-2308, at the smallest width: a tap meant for the offer must never reach a pill, which would start a billed run.
    await page.setViewportSize({ width: 320, height: 568 });
    await expect(page.getByRole("button", { name: "Run pipeline" })).toBeVisible();
    await expect(page.getByRole("button", { name: "Run to update" })).toBeVisible();
    for (const [tab, offers] of [
      ["Preview", 2],
      ["Steps", 1],
    ] as const) {
      await page.getByRole("tab", { name: tab }).click();
      await expect(page.locator(".mobile-body .sample-read__button")).toHaveCount(offers);
      const found = await walkOffersUnderPills(page);
      expect(found, tab).toMatchObject({ offers, fullyShown: offers, pills: 2 });
      expect(found.atPillLevel, `${tab}: an offer scrolls past the pills`).toBeGreaterThan(0);
      expect.soft(found.overlaps, `${tab}: offer under a pill`).toBe(0);
    }
    await page.setViewportSize({ width: 390, height: 844 });
    await page.getByRole("tab", { name: "Preview" }).click();

    await button.press("Enter");
    await expect(rows.getByRole("cell", { name: "row-4" })).toBeVisible();
    await expect(rows.getByRole("heading")).toBeFocused();
    expect(requests.sampleRequests()).toEqual(["GET /api/data-sources/:id/sample?load=true"]);
    expect(requests.unlisted()).toEqual([]);
  });
});
