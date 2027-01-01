import { expect, test, type Page } from "@playwright/test";

import {
  attachApiRequestCounter,
  MAX_WINDOW_TARGET,
  MAX_WINDOW_WITH_BACKGROUND,
  type ApiRequestCounter,
} from "./support/apiRequestCounter";
import { registerAndLogin } from "./support/auth";
import {
  AUTH,
  column,
  openPipeline,
  recordApi,
  seed,
  timedFilterEdit,
} from "./support/hel1632-live-output";

// HEL-1632: the pipeline page's live Output column, proven against the running app. The Output renders from the walked
// rows of its node with the panel renderers; a client-evaluable edit updates it with NO request (the network log shows only
// the one-time baseline history read at load); the caption, the "live" marker and the stale / updating / not-previewed states
// follow the draft. The 10-edit burst is re-measured with a chart Output on screen (design.md D6, C7): the step count must
// still update in under 100 ms (first edit) / 50 ms (edits 2-10), the HEL-1631 budget, never relaxed.

const tile = (page: Page, label: string) =>
  column(page).locator(".live-output__tile").filter({ hasText: label });
test.describe("HEL-1632 live Output column", () => {
  test.use({ viewport: { width: 1280, height: 800 } });
  test.setTimeout(150_000);

  let counter: ApiRequestCounter;
  test.beforeEach(({ page }) => {
    counter = attachApiRequestCounter(page);
  });
  test.afterEach(async ({ page: _page }, info) => {
    await counter.settle();
    const r = counter.report();
    console.log(`[HEL-1632 e2e] ${info.title}: ${counter.describe()}`);
    expect(r.count429, `rate-limited (429) responses: ${counter.describe()}`).toBe(0);
    expect(r.maxWindow, `worst 60s /api window: ${counter.describe()}`).toBeLessThanOrEqual(
      MAX_WINDOW_TARGET,
    );
    expect(r.maxWindowWithBackground, counter.describe()).toBeLessThanOrEqual(
      MAX_WINDOW_WITH_BACKGROUND,
    );
  });

  test("one baseline history read at load, then a burst of edits sends nothing and the Output follows the draft", async ({
    page,
    request,
  }) => {
    await registerAndLogin(page, request, { ...AUTH, label: "burst", isolate: true });
    const { pipelineId, chartId } = await seed(page);
    const histories: string[] = [];
    page.on("request", (r) => {
      const { pathname } = new URL(r.url());
      if (/\/api\/outputs\/[^/]+\/history$/.test(pathname)) histories.push(pathname);
    });
    await openPipeline(page, pipelineId);

    // The saved pipeline over the sample: no draft, so no "live" marker and the saved-pipeline caption.
    await expect(column(page).getByText("Run duration")).toBeVisible();
    await expect(
      column(page).getByText("Rendered from the saved pipeline over the cached sample."),
    ).toBeVisible();
    await expect(page.getByLabel("Output is live")).toHaveCount(0);
    await expect(tile(page, "Rows out")).toContainText("14");
    await expect(tile(page, "Rows out")).toContainText("same as last run");
    expect(histories, "one baseline history read at load").toEqual([
      `/api/outputs/${chartId}/history`,
    ]);

    const recording = recordApi(page);
    for (let k = 1; k <= 6; k += 1) {
      await timedFilterEdit(page, String(260 + 7 * k));
    }
    await page.waitForTimeout(1500);
    const requests = recording.stop();
    expect(requests, `requests during the burst: ${requests.join(", ")}`).toEqual([]);

    await expect(tile(page, "Rows out")).toContainText("8");
    await expect(tile(page, "Rows out")).toContainText("−6 vs last run");
    await expect(
      column(page).getByText("Rendered from the draft. Nothing is written until you save and run."),
    ).toBeVisible();
    await expect(column(page).getByLabel("Output is live")).toBeVisible();
    await expect(column(page).locator("canvas, svg").first()).toBeVisible();
    expect(histories).toHaveLength(1);
  });

  // HEL-1691: measured against the production build, like the HEL-1631 burst test; the tag is the whole opt-in.
  test(
    "the 10-edit burst with a chart Output on screen keeps the HEL-1631 latency budget; input to live-output update measured",
    { tag: "@prod-build" },
    async ({ page, request }) => {
      await registerAndLogin(page, request, { ...AUTH, label: "latency" });
      const { pipelineId } = await seed(page);
      await openPipeline(page, pipelineId);
      await expect(column(page).locator("canvas, svg").first()).toBeVisible();
      await expect(page.locator(".spine-row").first().locator(".spine-row__count")).toHaveText(
        "14",
      );

      const results: { count: number; live: number }[] = [];
      for (let k = 1; k <= 10; k += 1) {
        results.push(await timedFilterEdit(page, String(260 + 7 * k)));
      }
      const counts = results.map((r) => r.count);
      const lives = results.map((r) => r.live);
      console.log(
        `[HEL-1632 e2e] step-count latency ms: ${counts.map((n) => n.toFixed(1)).join(", ")}`,
      );
      console.log(
        `[HEL-1632 e2e] input to live-output ms: ${lives.map((n) => n.toFixed(1)).join(", ")}`,
      );
      expect(
        counts.every((ms) => ms >= 0),
        `every edit updated the count: ${counts}`,
      ).toBe(true);
      expect(counts[0], `first edit: ${counts}`).toBeLessThan(100);
      expect(Math.max(...counts.slice(1)), `edits 2-10: ${counts}`).toBeLessThan(50);
      await expect(tile(page, "Rows out")).toContainText("4");
    },
  );

  test("an error above the Output's node keeps the last good render and shows stale", async ({
    page,
    request,
  }) => {
    await registerAndLogin(page, request, { ...AUTH, label: "error", isolate: true });
    const { pipelineId } = await seed(page);
    await openPipeline(page, pipelineId);
    await page.getByRole("button", { name: /^Step 3:/ }).click();
    await expect(column(page).getByText("Avg minutes").first()).toBeVisible();
    const expression = page.getByRole("textbox", { name: /expression/i }).first();
    await expect(expression).toBeVisible();
    await expression.fill("$duration_s /");
    await expect(column(page).getByLabel("Output is stale")).toBeVisible();
    await expect(column(page).getByLabel("Output is live")).toHaveCount(0);
    await expect(column(page).getByText("Avg minutes").first()).toBeVisible();
  });
});
