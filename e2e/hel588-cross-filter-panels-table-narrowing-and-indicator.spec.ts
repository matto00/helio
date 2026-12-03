import { expect, test, type APIRequestContext, type Page } from "@playwright/test";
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

interface SeededDashboard {
  chartPanelTitle: string;
  tablePanelTitle: string;
  unrelatedPanelTitle: string;
}

/** Seeds one dashboard with three Output panels sharing a data source
 *  (region/revenue, 2 regions x 2 rows each): a pie CHART panel (clickable,
 *  mirrors hel572's own established click-reliability rationale for pie
 *  over bar/line), a TABLE panel bound to the SAME `region` column via
 *  `columnOrder` (the panel kind evaluation-1.md found broken live), and a
 *  Collection panel whose field mapping does NOT reference `region` (the
 *  "one that doesn't share the column" control). */
async function seedDashboard(page: Page, request: APIRequestContext): Promise<SeededDashboard> {
  const dashboardRes = await request.post("/api/dashboards", {
    data: { name: "HEL-588 cross-filter" },
    headers: { [CSRF_HEADER]: "1" },
  });
  expect(dashboardRes.status()).toBe(201);
  const dashboard = (await dashboardRes.json()) as { id: string };

  const sourceRes = await request.post("/api/data-sources", {
    data: {
      name: "HEL-588 Source",
      type: "static",
      columns: [
        { name: "region", type: "string", required: true },
        { name: "revenue", type: "integer", required: true },
      ],
      rows: [
        ["East", 100],
        ["East", 120],
        ["West", 150],
        ["West", 90],
      ],
    },
    headers: { [CSRF_HEADER]: "1" },
  });
  expect(sourceRes.status()).toBe(201);
  const source = (await sourceRes.json()) as { id: string };

  const pipelineRes = await request.post("/api/pipelines", {
    data: { name: "HEL-588 Pipeline", roots: [{ sourceId: source.id }] },
    headers: { [CSRF_HEADER]: "1" },
  });
  expect(pipelineRes.status()).toBe(201);
  const pipeline = (await pipelineRes.json()) as { id: string };

  const chartOutputRes = await request.post(`/api/pipelines/${pipeline.id}/outputs`, {
    data: {
      kind: "chart",
      name: "HEL-588 Chart Output",
      config: { chartType: "pie", fieldMapping: { xAxis: "region", yAxis: "revenue" } },
    },
    headers: { [CSRF_HEADER]: "1" },
  });
  expect(chartOutputRes.status()).toBe(201);
  const chartOutput = (await chartOutputRes.json()) as { id: string };

  const tableOutputRes = await request.post(`/api/pipelines/${pipeline.id}/outputs`, {
    data: {
      kind: "table",
      name: "HEL-588 Table Output",
      config: { fieldMapping: {}, columnOrder: ["region", "revenue"] },
    },
    headers: { [CSRF_HEADER]: "1" },
  });
  expect(tableOutputRes.status()).toBe(201);
  const tableOutput = (await tableOutputRes.json()) as { id: string };

  const collectionOutputRes = await request.post(`/api/pipelines/${pipeline.id}/outputs`, {
    data: {
      kind: "collection",
      name: "HEL-588 Collection Output",
      // Deliberately maps only `revenue` — never `region` — so this panel is
      // the "field mapping doesn't reference the filter's dimension" control.
      config: { fieldMapping: { value: "revenue" }, layout: "list" },
    },
    headers: { [CSRF_HEADER]: "1" },
  });
  expect(collectionOutputRes.status()).toBe(201);
  const collectionOutput = (await collectionOutputRes.json()) as { id: string };

  const runRes = await request.post(`/api/pipelines/${pipeline.id}/run`, {
    headers: { [CSRF_HEADER]: "1" },
  });
  expect(runRes.status()).toBe(200);

  for (const outputId of [chartOutput.id, tableOutput.id, collectionOutput.id]) {
    let rowCount = 0;
    for (let attempt = 0; attempt < 40 && rowCount === 0; attempt++) {
      const rowsRes = await request.get(`/api/outputs/${outputId}/rows`);
      if (rowsRes.status() === 200) {
        const body = (await rowsRes.json()) as { items?: unknown[] };
        rowCount = body.items?.length ?? 0;
      }
      if (rowCount === 0) await new Promise((r) => setTimeout(r, 250));
    }
    expect(rowCount, `output ${outputId} must materialize rows`).toBe(4);
  }

  const chartPanelTitle = "HEL-588 Chart Panel";
  const tablePanelTitle = "HEL-588 Table Panel";
  const unrelatedPanelTitle = "HEL-588 Unrelated Panel";

  const chartPanelRes = await request.post("/api/panels", {
    data: {
      dashboardId: dashboard.id,
      title: chartPanelTitle,
      type: "output",
      config: { outputId: chartOutput.id },
    },
    headers: { [CSRF_HEADER]: "1" },
  });
  expect(chartPanelRes.status()).toBe(201);
  const chartPanel = (await chartPanelRes.json()) as { id: string };

  // pie appearance — same rationale/geometry as hel572's own helper: a pie's
  // slices fill most of the canvas from the center outward, which is what
  // makes a blind coordinate click reliable.
  const chartPatchRes = await request.patch(`/api/panels/${chartPanel.id}`, {
    data: {
      appearance: {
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
      },
    },
    headers: { [CSRF_HEADER]: "1" },
  });
  expect(chartPatchRes.status()).toBe(200);

  const tablePanelRes = await request.post("/api/panels", {
    data: {
      dashboardId: dashboard.id,
      title: tablePanelTitle,
      type: "output",
      config: { outputId: tableOutput.id },
    },
    headers: { [CSRF_HEADER]: "1" },
  });
  expect(tablePanelRes.status()).toBe(201);
  const tablePanel = (await tablePanelRes.json()) as { id: string };

  const unrelatedPanelRes = await request.post("/api/panels", {
    data: {
      dashboardId: dashboard.id,
      title: unrelatedPanelTitle,
      type: "output",
      config: { outputId: collectionOutput.id },
    },
    headers: { [CSRF_HEADER]: "1" },
  });
  expect(unrelatedPanelRes.status()).toBe(201);
  const unrelatedPanel = (await unrelatedPanelRes.json()) as { id: string };

  const layoutRes = await request.post(`/api/dashboards/${dashboard.id}/auto-layout`, {
    data: {
      items: [
        { panelId: chartPanel.id, w: 5, h: 5 },
        { panelId: tablePanel.id, w: 5, h: 5 },
        { panelId: unrelatedPanel.id, w: 5, h: 5 },
      ],
    },
    headers: { [CSRF_HEADER]: "1" },
  });
  expect(layoutRes.status()).toBe(200);

  return { chartPanelTitle, tablePanelTitle, unrelatedPanelTitle };
}

test.describe("HEL-588 cross-filter panels (real backend, real browser)", () => {
  test.setTimeout(120_000);

  test("filtering by a chart selection narrows a Table-kind sibling panel's ACTUAL rendered rows (evaluation-1.md CR1/CR2)", async ({
    page,
    request,
  }) => {
    await registerAndLogin(page, request, { ...AUTH, label: "table-narrow" });
    const { chartPanelTitle, tablePanelTitle, unrelatedPanelTitle } = await seedDashboard(
      page,
      request,
    );
    await page.goto("/dashboards");

    const chartCard = page
      .locator(".panel-grid-card")
      .filter({ has: page.getByRole("heading", { name: chartPanelTitle }) });
    const tableCard = page
      .locator(".panel-grid-card")
      .filter({ has: page.getByRole("heading", { name: tablePanelTitle }) });
    const unrelatedCard = page
      .locator(".panel-grid-card")
      .filter({ has: page.getByRole("heading", { name: unrelatedPanelTitle }) });
    await expect(chartCard).toBeVisible();
    await expect(tableCard).toBeVisible();
    await expect(unrelatedCard).toBeVisible();

    // Before any filter: the table shows all 4 rows (2 East, 2 West).
    await expect(tableCard.getByRole("table")).toBeVisible();
    await expect(tableCard.getByRole("cell", { name: "East", exact: true })).toHaveCount(2);
    await expect(tableCard.getByRole("cell", { name: "West", exact: true })).toHaveCount(2);

    await clickPieChart(chartCard, page);
    const inspectDialog = page.getByRole("dialog", { name: `Inspect ${chartPanelTitle}` });
    await expect(inspectDialog).toBeVisible();
    await expect(inspectDialog.getByText(/^Showing rows for region: /)).toBeVisible();

    const filterButton = inspectDialog.getByRole("button", {
      name: /^Filter dashboard by region = /,
    });
    await expect(filterButton).toBeVisible();
    // Whichever region the pixel-scan click happened to land a slice on —
    // read it back from the button's own label so this assertion works
    // regardless of which of the two slices got hit.
    const filterButtonText = (await filterButton.textContent()) ?? "";
    const matchedRegion = filterButtonText.includes("East") ? "East" : "West";
    const otherRegion = matchedRegion === "East" ? "West" : "East";
    await filterButton.click();

    await expect(inspectDialog).toBeHidden();

    const indicator = page.getByRole("status").filter({ hasText: "Filtered by region" });
    await expect(indicator).toBeVisible();
    await expect(indicator).toContainText(`Filtered by region = ${matchedRegion}`);

    // THE regression this spec exists to prove: the Table panel's ACTUAL
    // rendered grid narrows to exactly the 2 matching-region rows — not just
    // its truncation disclosure (evaluation-1.md Phase 3's exact defect).
    await expect(tableCard.getByRole("cell", { name: matchedRegion, exact: true })).toHaveCount(2);
    await expect(tableCard.getByRole("cell", { name: otherRegion, exact: true })).toHaveCount(0);

    // The unrelated Collection panel (fieldMapping never references `region`)
    // is unaffected throughout.
    await expect(unrelatedCard.getByText("100", { exact: true })).toBeVisible();
    await expect(unrelatedCard.getByText("150", { exact: true })).toBeVisible();

    await page.screenshot({
      path: evidencePath("HEL-588", "table-narrowed-after-filter.png"),
    });

    // Clear-all restores every panel to unfiltered.
    await indicator.getByRole("button", { name: "Clear cross-filter" }).click();
    await expect(indicator).toBeHidden();
    await expect(tableCard.getByRole("cell", { name: "East", exact: true })).toHaveCount(2);
    await expect(tableCard.getByRole("cell", { name: "West", exact: true })).toHaveCount(2);

    await page.screenshot({
      path: evidencePath("HEL-588", "after-clear-filter-cr2.png"),
    });
  });

  // evaluation-1.md CR3 — the breakpoint sweep + light/dark toggle-without-
  // navigating the prior evaluation ran out of time to reach.
  test("CrossFilterIndicator renders correctly across breakpoints and both themes (evaluation-1.md CR3)", async ({
    page,
    request,
  }) => {
    await registerAndLogin(page, request, { ...AUTH, label: "cr3-sweep" });
    const { chartPanelTitle, tablePanelTitle } = await seedDashboard(page, request);
    // Deliberately at the DEFAULT test viewport for the click itself (matches
    // the CR1/CR2 spec above, whose pie-slice click is proven reliable there)
    // — the breakpoint sweep below only needs to resize AFTER the filter is
    // already active, since it's checking the INDICATOR's layout, not the
    // click geometry.
    await page.goto("/dashboards");

    const chartCard = page
      .locator(".panel-grid-card")
      .filter({ has: page.getByRole("heading", { name: chartPanelTitle }) });
    await clickPieChart(chartCard, page);
    const inspectDialog = page.getByRole("dialog", { name: `Inspect ${chartPanelTitle}` });
    await expect(inspectDialog).toBeVisible();
    await inspectDialog.getByRole("button", { name: /^Filter dashboard by region = / }).click();

    const indicator = page.getByRole("status").filter({ hasText: "Filtered by region" });
    await expect(indicator).toBeVisible();

    // Breakpoint sweep: DESIGN.md §4's canonical set (1440/1100/768/430).
    // The indicator must stay visible, legible, and non-overlapping with the
    // panel grid at every width — asserted via bounding-box containment
    // (never fully off-screen / zero-size) rather than a pixel diff.
    for (const width of [1440, 1100, 768, 430]) {
      await page.setViewportSize({ width, height: 900 });
      await expect(indicator).toBeVisible();
      const box = await indicator.boundingBox();
      expect(box, `indicator must have a real bounding box at width=${width}`).not.toBeNull();
      expect(box!.width).toBeGreaterThan(0);
      expect(box!.x).toBeGreaterThanOrEqual(0);
      expect(box!.x + box!.width).toBeLessThanOrEqual(width + 1);
      await page.screenshot({
        path: evidencePath("HEL-588", `cr3-breakpoint-${width}-dark.png`),
      });
    }

    await page.setViewportSize({ width: 1440, height: 900 });

    // Light/dark toggle WITHOUT navigating away (DESIGN.md's visual-cohesion
    // gate) — via the app's own command-palette toggle, the same real
    // affordance a user would use, not a direct DOM attribute write (the
    // app re-applies `data-theme` from React state on every render).
    await page.evaluate(() => (document.activeElement as HTMLElement | null)?.blur());
    await expect
      .poll(
        async () => {
          await page.keyboard.press("Control+k");
          return page.locator(".command-palette[open]").count();
        },
        { timeout: 15000 },
      )
      .toBeGreaterThan(0);
    await page.fill('input[aria-label="Search commands"]', "light theme");
    await page.getByRole("option", { name: "Switch to light theme" }).click();

    await expect(page.locator("html")).toHaveAttribute("data-theme", "light");
    // Toggling theme must not have navigated away or torn down the filter.
    await expect(indicator).toBeVisible();
    await expect(indicator).toContainText("Filtered by region");

    const tableCard = page
      .locator(".panel-grid-card")
      .filter({ has: page.getByRole("heading", { name: tablePanelTitle }) });
    await expect(tableCard.getByRole("table")).toBeVisible();

    await page.screenshot({
      path: evidencePath("HEL-588", "cr3-light-theme.png"),
    });
  });
});
