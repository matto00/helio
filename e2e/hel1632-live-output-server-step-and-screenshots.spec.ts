import { expect, test } from "@playwright/test";

import {
  attachApiRequestCounter,
  MAX_WINDOW_TARGET,
  type ApiRequestCounter,
} from "./support/apiRequestCounter";
import { registerAndLogin } from "./support/auth";
import { evidencePath } from "./support/evidencePath";
import {
  AUTH,
  column,
  openPipeline,
  recordApi,
  SAMPLE_URL,
  seed,
  timedFilterEdit,
} from "./support/hel1632-live-output";
import { setMotion } from "./support/motionPrimitivesSeed";

// HEL-1632: the pipeline page's live Output column, proven against the running app. The Output renders from the walked
// rows of its node with the panel renderers; a client-evaluable edit updates it with NO request (the network log shows only
// the one-time baseline history read at load); the caption, the "live" marker and the stale / updating / not-previewed states
// follow the draft. The 10-edit burst is re-measured with a chart Output on screen (design.md D6, C7): the step count must
// still update in under 100 ms (first edit) / 50 ms (edits 2-10), the HEL-1631 budget, never relaxed.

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
  });

  test("a server-only step shows updating, then live; Discard returns to the saved render with zero requests", async ({
    page,
    request,
  }) => {
    await registerAndLogin(page, request, { ...AUTH, label: "server" });
    const { pipelineId } = await seed(page, { serverStep: true });
    await page.route("**/draft-preview", async (route) => {
      await new Promise((r) => setTimeout(r, 1500));
      await route.continue();
    });
    await openPipeline(page, pipelineId);
    await page.getByRole("button", { name: /^Step 4:/ }).click();
    await expect(column(page).getByText("Converted").first()).toBeVisible();
    await page.getByRole("textbox", { name: "Destination field" }).fill("note_md");
    await expect(column(page).getByLabel("Output is updating")).toBeVisible();
    await expect(column(page).getByLabel("Output is live")).toBeVisible({ timeout: 10_000 });

    const recording = recordApi(page);
    await page.getByRole("button", { name: "Discard draft" }).click();
    await page.waitForTimeout(1500);
    expect(recording.stop()).toEqual([]);
    await expect(page.getByLabel("Output is live")).toHaveCount(0);
    // A server-only node has no client frame to show without a draft: saved rows, labelled "saved".
    await expect(column(page).getByText("Showing the last run.")).toBeVisible();
    await expect(column(page).getByLabel("Output is saved")).toBeVisible();
  });

  test("an Output below an AI step shows its saved data labelled stale", async ({
    page,
    request,
  }) => {
    await registerAndLogin(page, request, { ...AUTH, label: "ai" });
    const { pipelineId } = await seed(page, { aiStep: true });
    await openPipeline(page, pipelineId);
    await page.getByRole("button", { name: /^Step 1:/ }).click();
    await timedFilterEdit(page, "267");
    await page.getByRole("button", { name: /^Step 4:/ }).click();
    await expect(column(page).getByText("AI summary").first()).toBeVisible();
    await expect(column(page).getByLabel("Output is stale")).toBeVisible();
    await expect(
      column(page).getByText("Not previewed (AI step): showing the last run's data."),
    ).toBeVisible();
  });

  const WIDTHS = [
    { name: "1280", width: 1280, height: 800 },
    { name: "900", width: 900, height: 800 },
    { name: "375", width: 375, height: 812 },
    { name: "430", width: 430, height: 932 },
  ];
  for (const theme of ["light", "dark"] as const) {
    for (const w of WIDTHS) {
      test(`screenshots ${w.name} ${theme}`, async ({ page, request }) => {
        await page.setViewportSize({ width: w.width, height: w.height });
        await registerAndLogin(page, request, { ...AUTH, label: `shot${w.name}${theme}` });
        await page.addInitScript((t) => localStorage.setItem("helio-theme", t), theme);
        const { pipelineId } = await seed(page);
        if (w.width <= 768) {
          const sample = page.waitForResponse((r) => SAMPLE_URL.test(new URL(r.url()).pathname));
          await page.goto(`/pipelines/${pipelineId}`);
          await sample;
          await page.getByRole("tab", { name: "Preview" }).click();
          await column(page).scrollIntoViewIfNeeded();
        } else {
          await openPipeline(page, pipelineId);
          await timedFilterEdit(page, "281");
        }
        await page.waitForTimeout(800);
        await page.screenshot({ path: evidencePath("HEL-1632", `live-${w.name}-${theme}.png`) });
        if (w.name === "900") {
          await column(page).getByRole("button", { name: "Output" }).click();
          await expect(column(page).locator(".live-output__card")).toBeVisible();
          await page.waitForTimeout(500);
          await page.screenshot({
            path: evidencePath("HEL-1632", `live-${w.name}-${theme}-open.png`),
          });
        }
      });
    }
  }

  for (const motion of ["full", "subtle", "off"] as const) {
    test(`screenshot motion ${motion}`, async ({ page, request }) => {
      await registerAndLogin(page, request, { ...AUTH, label: `motion${motion}` });
      await setMotion(page.request, motion);
      const { pipelineId } = await seed(page);
      await openPipeline(page, pipelineId);
      await timedFilterEdit(page, "281");
      await page.waitForTimeout(800);
      await expect(page.locator("html")).toHaveAttribute("data-motion", motion);
      await page.screenshot({ path: evidencePath("HEL-1632", `live-motion-${motion}.png`) });
    });
  }
});
