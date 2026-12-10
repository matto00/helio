import { expect, test, type Locator } from "@playwright/test";
import { currentUserId, registerUser } from "./support/auth";
import { evidencePath } from "./support/evidencePath";
import { loginThenIsolate } from "./support/isolateLivePage";
import {
  CASES,
  CSRF,
  DAYS,
  deleteExact,
  postJson,
  recordId,
  rowsRun1,
  withChart,
  type Elem,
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

async function expectRendered(card: Locator) {
  await expect(card.locator("canvas").first()).toBeVisible({ timeout: 15_000 });
  await expect
    .poll(
      async () =>
        withChart(card, (chart) => (chart.getOption().series ?? []).length)
          .then((n) => n ?? 0)
          .catch(() => 0),
      { timeout: 15_000 },
    )
    .toBeGreaterThan(0);
}

const rowsRun2 = DAYS.map((d, i) => [d, 10 + i * 7]);

for (const { theme, width } of CASES) {
  const label = `${theme}-${width}`;
  test(`reference lines and bands render on a dashboard (${label})`, async ({ page, request }) => {
    test.setTimeout(240_000);
    page.setDefaultTimeout(20_000);
    await page.setViewportSize({ width: 1440, height: 1300 });
    await page.addInitScript((t) => window.localStorage.setItem("helio-theme", t as string), theme);
    const credentials = await registerUser(request, {
      prefix: `hel1306-${label}`,
      displayName: "HEL-1306",
      logEmail: false,
    });
    const userId = await currentUserId(request);
    recordId("user", userId);
    await loginThenIsolate(page, credentials);

    const created: { source?: string; pipeline?: string; dashboard?: string } = {};
    try {
      const source = await postJson<{ id: string }>(
        request,
        "/api/data-sources",
        {
          name: `HEL-1306 ci ${label}`,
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
        { name: `HEL-1306 pipeline ${label}`, roots: [{ sourceId: source.id }] },
        201,
      );
      created.pipeline = pipeline.id;
      recordId("pipeline", pipeline.id);
      const output = async (name: string, config: Record<string, unknown>) => {
        const out = await postJson<{ id: string }>(
          request,
          `/api/pipelines/${pipeline.id}/outputs`,
          {
            kind: "chart",
            name,
            config: {
              aggregation: null,
              fieldMapping: { xAxis: "day", yAxis: "value" },
              ...config,
            },
          },
          201,
        );
        recordId("output", out.id);
        return out;
      };
      const marked = await output("HEL-1306 Marked bar", {
        chartType: "bar",
        referenceLines: [{ value: 95, label: "SLO 95", tone: "warning" }, { value: 25 }],
        referenceBands: [{ from: 0, to: 20, label: "Healthy", tone: "success" }],
      });
      const control = await output("HEL-1306 Plain bar", { chartType: "bar" });
      const overlaid = await output("HEL-1306 Overlay line", {
        chartType: "line",
        compare: "previous_run",
        referenceLines: [{ value: 30 }],
      });
      const dashboard = await postJson<{ id: string }>(
        request,
        "/api/dashboards",
        { name: `HEL-1306 ${label}` },
        201,
      );
      created.dashboard = dashboard.id;
      recordId("dashboard", dashboard.id);

      const run = async () => {
        const res = await request.post(`/api/pipelines/${pipeline.id}/run`, {
          data: {},
          headers: CSRF,
        });
        expect(res.status(), await res.text()).toBe(200);
      };
      await run();
      const put = await request.put(`/api/data-sources/${source.id}/rows`, {
        data: { rows: rowsRun2 },
        headers: CSRF,
      });
      expect(put.status(), await put.text()).toBe(200);
      await run();

      const batch = await postJson<{ panels: { id: string; title: string }[] }>(
        request,
        "/api/panels/batch",
        {
          dashboardId: dashboard.id,
          panels: [
            ["HEL-1306 PanelMarked", marked.id],
            ["HEL-1306 PanelPlain", control.id],
            ["HEL-1306 PanelOverlay", overlaid.id],
          ].map(([title, outputId]) => ({ title, type: "output", config: { outputId } })),
        },
        201,
      );
      for (const p of batch.panels) recordId("panel", p.id);
      await postJson(
        request,
        `/api/dashboards/${dashboard.id}/auto-layout`,
        { items: batch.panels.map((p) => ({ panelId: p.id, w: 6, h: 5 })) },
        200,
      );

      await page.goto("/dashboards");
      await expect(page.locator("html")).toHaveAttribute("data-theme", theme);
      await page.getByText(`HEL-1306 ${label}`).first().click();
      if (width === 375) {
        await page.setViewportSize({ width: 375, height: 900 });
        await expect(page.locator(".mobile-panel-stack:not([aria-hidden='true'] *)")).toBeVisible();
      }
      const card = (title: string) =>
        page
          .locator(width === 375 ? ".mobile-panel-stack__item" : "article", { hasText: title })
          .first();
      const markedCard = card("HEL-1306 PanelMarked");
      const plainCard = card("HEL-1306 PanelPlain");
      const overlayCard = card("HEL-1306 PanelOverlay");
      for (const c of [markedCard, plainCard, overlayCard]) {
        await c.scrollIntoViewIfNeeded();
        await expectRendered(c);
      }
      await page.waitForTimeout(1500); // let the entry animation finish before measuring / shooting

      // 1. The marked bar: carrier present, extent widened to the threshold with zero kept, line + band.
      const info = await withChart(markedCard, (chart) => {
        const opt = chart.getOption();
        const carrier = (opt.series ?? []).find((s) => s.id === "__helio_reference_marks__");
        const m = chart.getModel();
        return {
          hasCarrier: carrier !== undefined,
          lineColour: carrier?.markLine?.data?.[0]?.lineStyle.color,
          bandColour: carrier?.markArea?.data?.[0]?.[0]?.itemStyle?.color,
          extent: m.getComponent("yAxis").axis.scale.getExtent(),
          barWidth: m.getSeriesByIndex(0).getData().getItemLayout(0)?.width,
          ...(() => {
            const r = (
              m.getComponent("grid") as unknown as {
                coordinateSystem: { getRect(): { x: number; width: number } };
              }
            ).coordinateSystem.getRect();
            // The widest rendered value-axis label (zrender text elements whose text is one of the axis's ticks).
            const ticks = new Set(
              (
                m.getComponent("yAxis") as unknown as {
                  axis: { scale: { getTicks(): Array<{ value: number }> } };
                }
              ).axis.scale
                .getTicks()
                .map((t) => String(t.value)),
            );
            const labels = (
              chart.getZr().storage.getDisplayList(true) as Array<{
                style?: { text?: unknown };
                getBoundingRect(): { width: number };
              }>
            ).filter((e) => e.style?.text !== undefined && ticks.has(String(e.style.text)));
            return {
              plotWidth: r.width,
              plotLeft: r.x,
              plotRight: r.x + r.width,
              labelWidth: Math.max(0, ...labels.map((e) => e.getBoundingRect().width)),
              labelCount: labels.length,
            };
          })(),
          legendData: JSON.stringify(opt.legend?.[0]?.data ?? []),
        };
      });
      console.log(`[HEL-1306 e2e] ${label} marked bar ${JSON.stringify(info)}`);
      expect(info?.hasCarrier).toBe(true);
      expect(info!.extent[0]).toBe(0);
      expect(info!.extent[1]).toBeGreaterThanOrEqual(95);
      expect(info!.legendData).not.toContain("__helio_reference_marks__");
      const plain = await withChart(plainCard, (chart) => {
        const m = chart.getModel();
        return {
          extent: m.getComponent("yAxis").axis.scale.getExtent(),
          barWidth: m.getSeriesByIndex(0).getData().getItemLayout(0)?.width,
          ...(() => {
            const r = (
              m.getComponent("grid") as unknown as {
                coordinateSystem: { getRect(): { x: number; width: number } };
              }
            ).coordinateSystem.getRect();
            // The widest rendered value-axis label (zrender text elements whose text is one of the axis's ticks).
            const ticks = new Set(
              (
                m.getComponent("yAxis") as unknown as {
                  axis: { scale: { getTicks(): Array<{ value: number }> } };
                }
              ).axis.scale
                .getTicks()
                .map((t) => String(t.value)),
            );
            const labels = (
              chart.getZr().storage.getDisplayList(true) as Array<{
                style?: { text?: unknown };
                getBoundingRect(): { width: number };
              }>
            ).filter((e) => e.style?.text !== undefined && ticks.has(String(e.style.text)));
            return {
              plotWidth: r.width,
              plotLeft: r.x,
              plotRight: r.x + r.width,
              labelWidth: Math.max(0, ...labels.map((e) => e.getBoundingRect().width)),
              labelCount: labels.length,
            };
          })(),
        };
      });
      console.log(`[HEL-1306 e2e] ${label} plain bar ${JSON.stringify(plain)}`);
      expect(plain!.extent[1]).toBeLessThan(95);
      // The marks must not change the plot or the bars (an empty bar carrier halves the bar). The grid sits at the
      // canvas edge and ECharts' outer bounds shrink it just enough to keep the value-axis labels on the canvas, so the
      // plot's LEFT edge follows the widest label (the marked axis runs to "100", the plain one's to "40": about one
      // digit, ~7px) and the bar widths may differ by that much. Four assertions, each catching a different break:
      // - right-edge pin: the plot's right edge is the same on both charts (0.5px), so a right-margin change or a
      //   right-side mark (a label or legend taking room there) fails.
      // - left-edge-vs-label pin: the left edges differ by exactly the difference of the widest rendered value-axis
      //   label widths (1px), so a left margin change beyond the label width fails.
      // - ratio equality: the bar-width ratio equals the plot-width ratio (0.005), so a change to the bar's share of
      //   its band (a carrier bar, a different gap) fails.
      // - 0.95 floor: the bar-width ratio stays above 0.95, so any shrink over 5% fails.
      expect(info!.labelCount, "marked chart value-axis labels found").toBeGreaterThan(0);
      expect(plain!.labelCount, "plain chart value-axis labels found").toBeGreaterThan(0);
      expect(
        Math.abs(info!.plotRight - plain!.plotRight),
        `plot right edge ${info!.plotRight} vs ${plain!.plotRight}`,
      ).toBeLessThan(0.5);
      expect(
        Math.abs(info!.plotLeft - plain!.plotLeft - (info!.labelWidth - plain!.labelWidth)),
        `plot left edge ${info!.plotLeft} vs ${plain!.plotLeft} must differ by the label widths ${info!.labelWidth} vs ${plain!.labelWidth}`,
      ).toBeLessThan(1);
      const barRatio = info!.barWidth! / plain!.barWidth!;
      const plotRatio = info!.plotWidth / plain!.plotWidth;
      expect(
        Math.abs(barRatio - plotRatio),
        `bar-width ratio ${barRatio} must equal plot-width ratio ${plotRatio}`,
      ).toBeLessThan(0.005);
      expect(barRatio).toBeGreaterThan(0.95);
      // Band label: above the bars at desktop; hidden in the compact 375 stack (design D5).
      const zs = await withChart(markedCard, (chart) => {
        const list = chart.getZr().storage.getDisplayList(true) as Array<{
          type?: string;
          z?: number;
          style?: { text?: string };
        }>;
        return {
          labelZ: list.find((e) => e.style?.text === "Healthy")?.z,
          barZs: list.filter((e) => e.type === "rect" && e.z === 2).length,
        };
      });
      console.log(`[HEL-1306 e2e] ${label} band label z ${JSON.stringify(zs)}`);
      if (width === 1440) {
        expect(zs!.barZs).toBeGreaterThan(0);
        expect(zs!.labelZ).toBeGreaterThan(2);
      } else {
        expect(zs!.labelZ).toBeUndefined();
      }
      await markedCard.screenshot({ path: evidencePath("HEL-1306", `marked-bar-${label}.png`) });

      // 2. Overlay line + neutral reference line: both drawn, tooltip trigger as without a mark.
      const overlay = await withChart(overlayCard, (chart) => {
        const opt = chart.getOption();
        return {
          names: (opt.series ?? []).map((s) => s.name ?? s.id ?? ""),
          trigger: opt.tooltip?.[0]?.trigger,
          legend: JSON.stringify(opt.legend?.[0]?.data ?? []),
        };
      });
      console.log(`[HEL-1306 e2e] ${label} overlay line ${JSON.stringify(overlay)}`);
      expect(overlay!.names.some((n) => n.startsWith("vs"))).toBe(true);
      expect(overlay!.names).toContain("__helio_reference_marks__");
      expect(overlay!.legend).not.toContain("__helio_reference_marks__");
      await overlayCard.screenshot({ path: evidencePath("HEL-1306", `overlay-line-${label}.png`) });

      // 3. Hovering a data series does not fade the marks (focus: "series" blurs everything else).
      await markedCard.scrollIntoViewIfNeeded();
      const box = (await markedCard.locator("canvas").first().boundingBox())!;
      const barPx = await withChart(markedCard, (chart) =>
        chart.convertToPixel({ seriesIndex: 0 }, [3, 10]),
      );
      await page.mouse.move(box.x + barPx![0], box.y + barPx![1]);
      await page.waitForTimeout(600);
      const hover = await readMarkOpacities(markedCard, info!.lineColour!, info!.bandColour!);
      console.log(`[HEL-1306 e2e] ${label} hover opacities ${JSON.stringify(hover)}`);
      expect(hover.line.length).toBeGreaterThan(0);
      expect(hover.band.length).toBeGreaterThan(0);
      for (const o of hover.line) expect(o).toBe(1);
      for (const o of hover.band) expect(o).toBeCloseTo(0.12, 2);
      await markedCard.screenshot({ path: evidencePath("HEL-1306", `hover-bar-${label}.png`) });
      await page.mouse.move(0, 0);

      // 4. Toggling the data series in the legend leaves the marks drawn.
      await withChart(markedCard, (chart) => {
        chart.dispatchAction({ type: "legendToggleSelect", name: "value" });
      });
      await page.waitForTimeout(600);
      const afterToggle = await readMarkOpacities(markedCard, info!.lineColour!, info!.bandColour!);
      console.log(`[HEL-1306 e2e] ${label} after legend toggle ${JSON.stringify(afterToggle)}`);
      expect(afterToggle.line.length).toBeGreaterThan(0);
      expect(afterToggle.band.length).toBeGreaterThan(0);
      await markedCard.screenshot({ path: evidencePath("HEL-1306", `legend-toggle-${label}.png`) });
    } finally {
      if (created.dashboard) await deleteExact(request, `/api/dashboards/${created.dashboard}`);
      if (created.pipeline) await deleteExact(request, `/api/pipelines/${created.pipeline}`);
      if (created.source) await deleteExact(request, `/api/data-sources/${created.source}`);
    }
  });
}

/** Opacities of the live canvas elements painted in the line colour / band colour. */
async function readMarkOpacities(card: Locator, lineColour: string, bandColour: string) {
  return withChart(
    card,
    (chart, _canvas, [line, band]) => {
      const list = chart.getZr().storage.getDisplayList(true);
      const opacity = (e: Elem) => (e.style?.opacity === undefined ? 1 : e.style.opacity);
      return {
        line: list
          .filter((e) => !e.invisible && e.style?.stroke === line && e.type !== "text")
          .map(opacity),
        band: list
          .filter((e) => !e.invisible && e.style?.fill === band && e.type !== "text")
          .map(opacity),
      };
    },
    [lineColour, bandColour],
  ) as Promise<{ line: number[]; band: number[] }>;
}
