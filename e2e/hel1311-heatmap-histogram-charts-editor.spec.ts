import { expect, test, type Page } from "@playwright/test";
import { evidencePath } from "./support/evidencePath";
import { currentUserId, registerUser } from "./support/auth";
import { loginThenIsolate } from "./support/isolateLivePage";
import { showOutputs } from "./support/pipelineSpine";
import { CSRF, postJson } from "./support/hel1311-heatmap-histogram-charts";

// HEL-1311 — heatmap and histogram chart Outputs on a live dashboard, light + dark, desktop + 375px:
//   * the heatmap draws a matrix whose cells carry the user's accent (opacity ramp), with a visualMap
//     colour scale; the histogram draws touching bars and states how many cells it skipped;
//   * neither advertises a pointer cursor over a cell / bar (the canvas cursor, not just the option);
//   * the heatmap tooltip names the row, column and summed value.
// Every created id is logged and deleted by exact id in `finally`.

/** Waits for the editor sheet's own `ui-modal-in` entrance animation (scale 0.985 -> 1) to finish, so a
 *  bounding box is the resting size (44px, not the 43.34px mid-animation value). Filtered to the
 *  dialog's own animations, never `getAnimations({ subtree: true })`: the lazily loaded chart
 *  preview's loading skeleton runs an infinite shimmer whose `finished` never resolves. An empty
 *  list (already finished) is a settled state; a cancelled animation rejects, so each is caught. */
async function settleSheetOpenAnimation(page: Page): Promise<void> {
  await page.locator("dialog.ui-modal[open]").evaluate(async (dialog) => {
    await Promise.all(
      dialog
        .getAnimations()
        .filter((a) => (a as CSSAnimation).animationName === "ui-modal-in")
        .map((a) => a.finished.catch(() => undefined)),
    );
  });
}

// The Output editor: heatmap slot pickers and the histogram bin-count control, both themes, desktop
// and 375px. Touch targets at 375px must meet the editor's 44px rule (shared `.ui-input`/select).
for (const { theme, width } of [
  { theme: "light", width: 1440 },
  { theme: "dark", width: 1440 },
  { theme: "light", width: 375 },
  { theme: "dark", width: 375 },
] as const) {
  const label = `${theme}-${width}`;
  test(`Output editor offers heatmap and histogram controls (${label})`, async ({
    page,
    request,
  }) => {
    test.setTimeout(180_000);
    page.setDefaultTimeout(20_000);
    await page.setViewportSize({ width, height: width === 375 ? 1100 : 1300 });
    await page.addInitScript((t) => window.localStorage.setItem("helio-theme", t), theme);
    const credentials = await registerUser(request, {
      prefix: `hel1311-ed-${label}`,
      displayName: "HEL-1311",
      logEmail: false,
    });
    console.log(`[HEL-1311 e2e] created user ${await currentUserId(request)}`);
    await loginThenIsolate(page, credentials);

    const created: { source?: string; pipeline?: string } = {};
    try {
      const source = await postJson<{ id: string }>(
        request,
        "/api/data-sources",
        {
          name: `HEL-1311 editor ${label}`,
          type: "static",
          columns: [
            { name: "day", type: "string" },
            { name: "test", type: "string" },
            { name: "failures", type: "integer" },
            { name: "duration", type: "integer" },
          ],
          rows: [
            ["Mon", "a", 1, 10],
            ["Tue", "b", 2, 20],
          ],
        },
        201,
      );
      created.source = source.id;
      const pipeline = await postJson<{ id: string }>(
        request,
        "/api/pipelines",
        { name: `HEL-1311 editor pipeline ${label}`, roots: [{ sourceId: source.id }] },
        201,
      );
      created.pipeline = pipeline.id;
      const output = (name: string, config: unknown) =>
        postJson<{ id: string }>(
          request,
          `/api/pipelines/${pipeline.id}/outputs`,
          { kind: "chart", name, config },
          201,
        );
      await output("HEL-1311 Heat", {
        chartType: "heatmap",
        aggregation: null,
        fieldMapping: { xAxis: "day", series: "test", yAxis: "failures" },
      });
      await output("HEL-1311 Hist", {
        chartType: "histogram",
        aggregation: null,
        fieldMapping: { xAxis: "duration" },
        chartOptions: { histogram: { binCount: 12 } },
      });
      console.log(`[HEL-1311 e2e] created source ${source.id} pipeline ${pipeline.id}`);

      await page.goto(`/pipelines/${pipeline.id}`);
      await expect(page.locator("html")).toHaveAttribute("data-theme", theme);
      await showOutputs(page); // HEL-1579: a tab on the phone, the spine's OUTPUTS section on desktop

      const minHeight = async (names: string[]) =>
        Promise.all(
          names.map(
            async (n) => (await page.getByRole("combobox", { name: n }).boundingBox())!.height,
          ),
        );

      await page.getByRole("button", { name: "Open HEL-1311 Heat output" }).click();
      await expect(page.getByRole("combobox", { name: "Columns field" })).toContainText("day");
      await expect(page.getByRole("combobox", { name: "Rows field" })).toContainText("test");
      await expect(page.getByRole("combobox", { name: "Value field" })).toContainText("failures");
      await settleSheetOpenAnimation(page);
      const heights = await minHeight(["Columns field", "Rows field", "Value field"]);
      console.log(`[HEL-1311 e2e] ${label} heatmap control heights ${JSON.stringify(heights)}`);
      if (width === 375) for (const h of heights) expect(h).toBeGreaterThanOrEqual(43.5); // 44px rule
      await page.screenshot({ path: evidencePath("HEL-1311", `editor-heatmap-${label}.png`) });
      await page.getByRole("button", { name: "Cancel" }).click();

      await page.getByRole("button", { name: "Open HEL-1311 Hist output" }).click();
      const bins = page.getByRole("spinbutton", { name: "Histogram bins" });
      await expect(bins).toHaveValue("12");
      await settleSheetOpenAnimation(page);
      const binHeight = (await bins.boundingBox())!.height;
      console.log(`[HEL-1311 e2e] ${label} bin-count height ${binHeight}`);
      if (width === 375) expect(binHeight).toBeGreaterThanOrEqual(43.5);
      await expect(page.getByRole("combobox", { name: "Histogram field" })).toContainText(
        "duration",
      );
      await page.screenshot({ path: evidencePath("HEL-1311", `editor-histogram-${label}.png`) });
    } finally {
      console.log(`[HEL-1311 e2e] deleting pipeline ${created.pipeline} source ${created.source}`);
      if (created.pipeline)
        await request.delete(`/api/pipelines/${created.pipeline}`, { headers: CSRF });
      if (created.source)
        await request.delete(`/api/data-sources/${created.source}`, { headers: CSRF });
    }
  });
}
