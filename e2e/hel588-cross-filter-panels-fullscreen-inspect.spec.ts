import { expect, test } from "@playwright/test";
import { evidencePath } from "./support/evidencePath";
import { registerAndLogin } from "./support/auth";
import { CSRF_HEADER, AUTH, clickPieChart } from "./support/hel588-cross-filter-panels";

// HEL-1288 — parallel mode, scoped to this file: every test registers its own user and seeds its
// own data (no shared user/dashboard, no beforeAll/afterAll), so tests are independently
// schedulable — they spread across the 2 workers and across `--shard` boundaries instead of
// forming one serial group.
test.describe.configure({ mode: "parallel" });

// HEL-588 — live-browser verification of dashboard-scoped cross-filtering,
// specifically the Table-kind narrowing defect evaluation-1.md CR1/CR2
// found and required a live re-check for: a Table-kind sibling panel's
// truncation disclosure narrowed correctly while its ACTUALLY-RENDERED grid
// (driven by `paginationRows`, a code path this suite's mocked unit tests
// never exercised) did not. This spec seeds real data via the app's own
// APIs (mirroring hel572-chart-click-drilldown.spec.ts's established
// pattern) and drives the interaction through a real browser/canvas click,
// so it proves what a mocked `usePanelData` test structurally cannot.

test.describe("HEL-588 cross-filter panels (real backend, real browser)", () => {
  test.setTimeout(120_000);

  // evaluation-3.md CR1/CR2/CR3 — grid-context and Fullscreen-nested Inspect
  // must show the SAME row content for the identical click selection while a
  // cross-filter is active. Uses a DIMENSION-MISMATCH panel (plotted by
  // "region", filterable by "quarter" via an unrelated fieldMapping slot) —
  // evaluation-3.md's own repro rationale: a same-dimension panel (like the
  // CR1/CR2 test above) masks this exact bug, since the cross-filter's own
  // narrowing and the click-selection's narrowing would coincide either way.
  test("grid and Fullscreen Inspect agree on row content for a dimension-mismatch panel under an active cross-filter (evaluation-3.md CR1-CR3)", async ({
    page,
    request,
  }) => {
    await registerAndLogin(page, request, { ...AUTH, label: "dim-mismatch" });

    const dashboardRes = await request.post("/api/dashboards", {
      data: { name: "HEL-588 dimension mismatch" },
      headers: { [CSRF_HEADER]: "1" },
    });
    const dashboard = (await dashboardRes.json()) as { id: string };

    // Panel A's own source: quarter-only, 2 rows — a clean 2-slice pie so a
    // pixel-scan click reliably lands on ONE of exactly two quarters (read
    // back from the resulting Inspect text, never assumed).
    const quarterSourceRes = await request.post("/api/data-sources", {
      data: {
        name: "HEL-588 Quarter Source",
        type: "static",
        columns: [
          { name: "quarter", type: "string", required: true },
          { name: "revenue", type: "integer", required: true },
        ],
        rows: [
          ["Q1", 1000],
          ["Q2", 2000],
        ],
      },
      headers: { [CSRF_HEADER]: "1" },
    });
    const quarterSource = (await quarterSourceRes.json()) as { id: string };
    const quarterPipelineRes = await request.post("/api/pipelines", {
      data: { name: "HEL-588 Quarter Pipeline", roots: [{ sourceId: quarterSource.id }] },
      headers: { [CSRF_HEADER]: "1" },
    });
    const quarterPipeline = (await quarterPipelineRes.json()) as { id: string };
    const quarterOutputRes = await request.post(`/api/pipelines/${quarterPipeline.id}/outputs`, {
      data: {
        kind: "chart",
        name: "HEL-588 Quarter Output",
        config: { chartType: "pie", fieldMapping: { xAxis: "quarter", yAxis: "revenue" } },
      },
      headers: { [CSRF_HEADER]: "1" },
    });
    const quarterOutput = (await quarterOutputRes.json()) as { id: string };
    await request.post(`/api/pipelines/${quarterPipeline.id}/run`, {
      headers: { [CSRF_HEADER]: "1" },
    });

    // Panel B's own source: region x quarter (2x2 = 4 rows, one per
    // combination), plotted by "region" but ALSO filterable by "quarter" via
    // the "annotation" fieldMapping slot — the dimension mismatch.
    const regionQuarterRows: [string, number, string][] = [
      ["East", 100, "Q1"],
      ["West", 105, "Q1"],
      ["East", 200, "Q2"],
      ["West", 205, "Q2"],
    ];
    const regionSourceRes = await request.post("/api/data-sources", {
      data: {
        name: "HEL-588 Region Source",
        type: "static",
        columns: [
          { name: "region", type: "string", required: true },
          { name: "revenue", type: "integer", required: true },
          { name: "quarter", type: "string", required: true },
        ],
        rows: regionQuarterRows,
      },
      headers: { [CSRF_HEADER]: "1" },
    });
    const regionSource = (await regionSourceRes.json()) as { id: string };
    const regionPipelineRes = await request.post("/api/pipelines", {
      data: { name: "HEL-588 Region Pipeline", roots: [{ sourceId: regionSource.id }] },
      headers: { [CSRF_HEADER]: "1" },
    });
    const regionPipeline = (await regionPipelineRes.json()) as { id: string };
    const regionOutputRes = await request.post(`/api/pipelines/${regionPipeline.id}/outputs`, {
      data: {
        kind: "chart",
        name: "HEL-588 Region Output",
        config: {
          chartType: "pie",
          fieldMapping: { xAxis: "region", yAxis: "revenue", annotation: "quarter" },
        },
      },
      headers: { [CSRF_HEADER]: "1" },
    });
    const regionOutput = (await regionOutputRes.json()) as { id: string };
    await request.post(`/api/pipelines/${regionPipeline.id}/run`, {
      headers: { [CSRF_HEADER]: "1" },
    });

    for (const outputId of [quarterOutput.id, regionOutput.id]) {
      let rowCount = 0;
      for (let attempt = 0; attempt < 40 && rowCount === 0; attempt++) {
        const rowsRes = await request.get(`/api/outputs/${outputId}/rows`);
        if (rowsRes.status() === 200) {
          const body = (await rowsRes.json()) as { items?: unknown[] };
          rowCount = body.items?.length ?? 0;
        }
        if (rowCount === 0) await new Promise((r) => setTimeout(r, 250));
      }
      expect(rowCount, `output ${outputId} must materialize rows`).toBeGreaterThan(0);
    }

    const quarterPanelTitle = "HEL-588 Quarter Panel";
    const regionPanelTitle = "HEL-588 Region Panel";
    const quarterPanelRes = await request.post("/api/panels", {
      data: {
        dashboardId: dashboard.id,
        title: quarterPanelTitle,
        type: "output",
        config: { outputId: quarterOutput.id },
      },
      headers: { [CSRF_HEADER]: "1" },
    });
    const quarterPanel = (await quarterPanelRes.json()) as { id: string };
    const regionPanelRes = await request.post("/api/panels", {
      data: {
        dashboardId: dashboard.id,
        title: regionPanelTitle,
        type: "output",
        config: { outputId: regionOutput.id },
      },
      headers: { [CSRF_HEADER]: "1" },
    });
    const regionPanel = (await regionPanelRes.json()) as { id: string };

    // hel572-chart-click-drilldown.spec.ts's own root-cause note (repeated
    // here after re-discovering it live): the OUTPUT's own `config.chartType`
    // is NEVER read for rendering — only the PANEL's `appearance.chart
    // .chartType` is. Both panels need this PATCH or they render as the
    // default line chart, which `clickPieChart`'s pixel-scan cannot reliably
    // hit (probe-confirmed: omitting this made the first run of this test
    // click blank canvas space and fall through to the Customize dialog).
    const pieAppearance = {
      background: "transparent",
      color: "inherit",
      transparency: 0,
      chart: {
        seriesColors: [],
        legend: { show: true, position: "top" },
        tooltip: { enabled: true },
        axisLabels: { x: { show: true }, y: { show: true } },
        chartType: "pie",
      },
    };
    await request.patch(`/api/panels/${quarterPanel.id}`, {
      data: { appearance: pieAppearance },
      headers: { [CSRF_HEADER]: "1" },
    });
    await request.patch(`/api/panels/${regionPanel.id}`, {
      data: { appearance: pieAppearance },
      headers: { [CSRF_HEADER]: "1" },
    });

    await request.post(`/api/dashboards/${dashboard.id}/auto-layout`, {
      data: {
        items: [
          { panelId: quarterPanel.id, w: 5, h: 5 },
          { panelId: regionPanel.id, w: 5, h: 5 },
        ],
      },
      headers: { [CSRF_HEADER]: "1" },
    });

    await page.goto("/dashboards");

    // Step 1 — click Panel A's pie, open Inspect, set the cross-filter from
    // WHICHEVER quarter the pixel-scan actually landed on (never assumed).
    const quarterCard = page
      .locator(".panel-grid-card")
      .filter({ has: page.getByRole("heading", { name: quarterPanelTitle }) });
    await clickPieChart(quarterCard, page);
    const quarterInspect = page.getByRole("dialog", { name: `Inspect ${quarterPanelTitle}` });
    await expect(quarterInspect).toBeVisible();
    const quarterFilterButton = quarterInspect.getByRole("button", {
      name: /^Filter dashboard by quarter = /,
    });
    const quarterFilterText = (await quarterFilterButton.textContent()) ?? "";
    const activeQuarter = quarterFilterText.includes("Q1") ? "Q1" : "Q2";
    await quarterFilterButton.click();
    await expect(quarterInspect).toBeHidden();

    const indicator = page.getByRole("status").filter({ hasText: "Filtered by quarter" });
    await expect(indicator).toContainText(`Filtered by quarter = ${activeQuarter}`);

    // Step 2 — click Panel B's (dimension-mismatch) pie, open its
    // grid-context Inspect, and record which region got clicked plus the
    // exact row content shown.
    const regionCard = page
      .locator(".panel-grid-card")
      .filter({ has: page.getByRole("heading", { name: regionPanelTitle }) });
    await clickPieChart(regionCard, page);
    const gridInspect = page.getByRole("dialog", { name: `Inspect ${regionPanelTitle}` });
    await expect(gridInspect).toBeVisible();
    await expect(gridInspect.getByText(/^Showing rows for region: /)).toBeVisible();
    const gridInspectText =
      (await gridInspect.getByText(/^Showing rows for region: /).textContent()) ?? "";
    const clickedRegion = gridInspectText.includes("East") ? "East" : "West";

    // Correct behavior: with the active cross-filter narrowing Panel B to
    // ONE quarter, clicking one region shows EXACTLY 1 row (that
    // region+quarter's own revenue) — never both quarters' rows for that
    // region.
    const gridTable = gridInspect.getByRole("table");
    await expect(gridTable).toHaveAttribute("aria-rowcount", "2"); // 1 header + 1 data row
    const expectedRevenue = regionQuarterRows.find(
      ([region, , quarter]) => region === clickedRegion && quarter === activeQuarter,
    )?.[1];
    await expect(gridInspect).toContainText(String(expectedRevenue));

    // Dismiss via Escape (selection survives, per spec.md) — a real browser's
    // native <dialog> backdrop otherwise intercepts every subsequent click
    // (unlike the jsdom unit test's own trivial showModal()/close() stub,
    // which enforces no such backdrop).
    await page.keyboard.press("Escape");
    await expect(gridInspect).toBeHidden();

    // Step 3 — open Panel B's Fullscreen, click its OWN chart for the SAME
    // clicked region (read back to confirm, since the fullscreen pie's own
    // rendered geometry differs from the grid card's and a fixed pixel
    // offset can land on a different slice there).
    await regionCard.getByRole("button", { name: `Fullscreen ${regionPanelTitle}` }).click();
    const fullscreenDialog = page.getByRole("dialog", { name: `${regionPanelTitle} fullscreen` });
    await expect(fullscreenDialog).toBeVisible();
    await clickPieChart(fullscreenDialog, page);
    const fullscreenInspect = fullscreenDialog.getByRole("dialog", {
      name: `Inspect ${regionPanelTitle}`,
    });
    await expect(fullscreenInspect).toBeVisible();
    await expect(fullscreenInspect.getByText(/^Showing rows for region: /)).toBeVisible();
    const fullscreenInspectText =
      (await fullscreenInspect.getByText(/^Showing rows for region: /).textContent()) ?? "";
    const fullscreenClickedRegion = fullscreenInspectText.includes("East") ? "East" : "West";

    // THE regression this test guards: Fullscreen's nested Inspect must show
    // EXACTLY 1 row for whichever region it clicked — never both quarters'
    // rows for that region (the bug: a shared, un-filtered rawRows/headers
    // prop feeding both PanelContent and the nested Inspect).
    const fullscreenTable = fullscreenInspect.getByRole("table");
    await expect(fullscreenTable).toHaveAttribute("aria-rowcount", "2");
    const fullscreenExpectedRevenue = regionQuarterRows.find(
      ([region, , quarter]) => region === fullscreenClickedRegion && quarter === activeQuarter,
    )?.[1];
    await expect(fullscreenInspect).toContainText(String(fullscreenExpectedRevenue));

    await page.screenshot({
      path: evidencePath("HEL-588", "fullscreen-inspect-dimension-mismatch-fixed.png"),
    });
  });
});
