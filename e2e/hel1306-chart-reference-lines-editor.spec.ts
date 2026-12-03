import { expect, test } from "@playwright/test";
import { currentUserId, registerUser } from "./support/auth";
import { evidencePath } from "./support/evidencePath";
import { loginThenIsolate } from "./support/isolateLivePage";
import { showOutputs } from "./support/pipelineSpine";
import {
  CASES,
  deleteExact,
  postJson,
  recordId,
  rowsRun1,
  withChart,
} from "./support/hel1306-chart-reference-lines";

// HEL-1306 -- reference lines and bands on a live dashboard, light + dark, desktop + 375px.
//   * a bar chart whose threshold (95) lies ABOVE its data (max 40) draws the labelled line and a band, and
//     the value axis was widened to include it with zero kept;
//   * the marks do not change the bar width (an identical Output without marks is the control);
//   * a line chart with the "vs previous run" overlay and a NEUTRAL reference line draws both, and the
//     carrier adds no legend entry;
//   * toggling a data series in the legend does not remove the marks, and hovering a data series
//     does not fade them (read from the live ECharts display list).
// Every created id is logged, appended to the evidence file named by HEL1306_IDS_FILE (when set) the moment
// it exists, and deleted by exact id in `finally` (including after a timeout failure).

// The Output editor: the Reference lines / bands section, both themes, desktop and 375px. Adds a line
// and a band through the UI, checks the preview draws them, the invalid state blocks Save, and the 44px
// touch rule holds at 375px.
for (const { theme, width } of CASES) {
  const label = `${theme}-${width}`;
  test(`Output editor edits reference lines and bands (${label})`, async ({ page, request }) => {
    test.setTimeout(180_000);
    page.setDefaultTimeout(20_000);
    await page.setViewportSize({ width, height: width === 375 ? 1500 : 1300 });
    await page.addInitScript((t) => window.localStorage.setItem("helio-theme", t as string), theme);
    const credentials = await registerUser(request, {
      prefix: `hel1306-ed-${label}`,
      displayName: "HEL-1306",
      logEmail: false,
    });
    recordId("user", await currentUserId(request));
    await loginThenIsolate(page, credentials);

    const created: { source?: string; pipeline?: string } = {};
    try {
      const source = await postJson<{ id: string }>(
        request,
        "/api/data-sources",
        {
          name: `HEL-1306 editor ${label}`,
          type: "static",
          columns: [
            { name: "day", type: "string" },
            { name: "value", type: "integer" },
          ],
          rows: rowsRun1,
        },
        201,
      );
      created.source = source.id;
      recordId("data-source", source.id);
      const pipeline = await postJson<{ id: string }>(
        request,
        "/api/pipelines",
        { name: `HEL-1306 editor pipeline ${label}`, roots: [{ sourceId: source.id }] },
        201,
      );
      created.pipeline = pipeline.id;
      recordId("pipeline", pipeline.id);
      const out = await postJson<{ id: string }>(
        request,
        `/api/pipelines/${pipeline.id}/outputs`,
        {
          kind: "chart",
          name: "HEL-1306 Editor bar",
          config: {
            chartType: "bar",
            aggregation: null,
            fieldMapping: { xAxis: "day", yAxis: "value" },
          },
        },
        201,
      );
      recordId("output", out.id);

      await page.goto(`/pipelines/${pipeline.id}`);
      await expect(page.locator("html")).toHaveAttribute("data-theme", theme);
      await showOutputs(page); // HEL-1579: a tab on the phone, the spine's OUTPUTS section on desktop
      await page.getByRole("button", { name: "Open HEL-1306 Editor bar output" }).click();

      await page.getByRole("button", { name: "Add line" }).click();
      await page.getByRole("textbox", { name: "Line 1 value" }).fill("95");
      await page.getByRole("textbox", { name: "Line 1 label" }).fill("SLO 95");
      await page.getByRole("combobox", { name: "Line 1 tone" }).click();
      await page.getByRole("option", { name: "Warning" }).click();
      await page.getByRole("button", { name: "Add band" }).click();
      await page.getByRole("textbox", { name: "Band 1 from" }).fill("0");
      await page.getByRole("textbox", { name: "Band 1 to" }).fill("20");
      await page.getByRole("textbox", { name: "Band 1 label" }).fill("Healthy");
      await page.getByRole("combobox", { name: "Band 1 tone" }).click();
      await page.getByRole("option", { name: "Good" }).click();

      const heights = await Promise.all(
        [
          page.getByRole("textbox", { name: "Line 1 value" }),
          page.getByRole("textbox", { name: "Line 1 label" }),
          page.getByRole("combobox", { name: "Line 1 tone" }),
          page.getByRole("textbox", { name: "Band 1 from" }),
        ].map(async (l) => (await l.boundingBox())!.height),
      );
      // The icon-only remove button keeps its painted box and reaches 44px with a hit expander.
      const removeExpander = await page
        .getByRole("button", { name: "Remove line 1" })
        .evaluate((el) => getComputedStyle(el, "::after").height);
      console.log(
        `[HEL-1306 e2e] ${label} editor control heights ${JSON.stringify(heights)} remove expander ${removeExpander}`,
      );
      if (width === 375) {
        for (const h of heights) expect(h).toBeGreaterThanOrEqual(43);
        expect(removeExpander).toBe("44px");
      }

      // The preview card draws the unsaved marks from the same renderer.
      await expect(page.locator(".output-preview-pane__chart canvas").first()).toBeVisible();
      await page.waitForTimeout(1500);
      await page.getByRole("group", { name: "Reference lines" }).scrollIntoViewIfNeeded();
      await page.screenshot({ path: evidencePath("HEL-1306", `editor-${label}.png`) });
      const preview = page.locator(".output-preview-pane__chart");
      const previewMarks = await withChart(preview, (chart) => {
        const carrier = (chart.getOption().series ?? []).find(
          (s) => s.id === "__helio_reference_marks__",
        );
        return {
          lines: carrier?.markLine?.data?.length ?? 0,
          bands: carrier?.markArea?.data?.length ?? 0,
        };
      });
      expect(previewMarks).toEqual({ lines: 1, bands: 1 });

      // An invalid draft blocks Save with an inline error.
      await page.getByRole("textbox", { name: "Band 1 to" }).fill("0");
      await expect(
        page.getByRole("alert").filter({ hasText: "From must be less than To." }),
      ).toBeVisible();
      await expect(page.getByRole("button", { name: "Save" })).toBeDisabled();
      await page.screenshot({ path: evidencePath("HEL-1306", `editor-invalid-${label}.png`) });
      await page.getByRole("textbox", { name: "Band 1 to" }).fill("20");
      await expect(page.getByRole("button", { name: "Save" })).toBeEnabled();

      // Save persists exactly the two new keys, readable from the API.
      await page.getByRole("button", { name: "Save" }).click();
      await expect
        .poll(async () => {
          const res = await request.get(`/api/outputs/${out.id}`);
          const cfg = ((await res.json()) as { config: Record<string, unknown> }).config;
          return { lines: cfg.referenceLines, bands: cfg.referenceBands };
        })
        .toEqual({
          lines: [{ value: 95, label: "SLO 95", tone: "warning" }],
          bands: [{ from: 0, to: 20, label: "Healthy", tone: "success" }],
        });
    } finally {
      if (created.pipeline) await deleteExact(request, `/api/pipelines/${created.pipeline}`);
      if (created.source) await deleteExact(request, `/api/data-sources/${created.source}`);
    }
  });
}
