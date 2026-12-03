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

  // tasks.md 7.1 — a sibling with > 200 rows, exercising the D7 truncation
  // disclosure ALONGSIDE the actual grid narrowing (evaluation-1.md Phase 3's
  // exact scenario: a Table panel's disclosure correctly said "50 of 200
  // loaded rows match" while its grid stayed unfiltered — this test proves
  // the two now agree).
  test("a cross-filtered Table panel's truncation disclosure matches its actually-rendered rows when > 200 rows are loaded", async ({
    page,
    request,
  }) => {
    await registerAndLogin(page, request, { ...AUTH, label: "truncation" });

    const dashboardRes = await request.post("/api/dashboards", {
      data: { name: "HEL-588 truncation" },
      headers: { [CSRF_HEADER]: "1" },
    });
    const dashboard = (await dashboardRes.json()) as { id: string };

    // 150 East rows followed by 60 West rows (210 total) — usePanelData's
    // page-0 fetch (200 rows) loads all 150 East rows plus the first 50 of
    // the 60 West rows, leaving `hasMore: true` (10 West rows unloaded).
    const rows: [string, number][] = [];
    for (let i = 0; i < 150; i++) rows.push(["East", 100 + i]);
    for (let i = 0; i < 60; i++) rows.push(["West", 500 + i]);

    const sourceRes = await request.post("/api/data-sources", {
      data: {
        name: "HEL-588 Truncation Source",
        type: "static",
        columns: [
          { name: "region", type: "string", required: true },
          { name: "revenue", type: "integer", required: true },
        ],
        rows,
      },
      headers: { [CSRF_HEADER]: "1" },
    });
    const source = (await sourceRes.json()) as { id: string };
    const pipelineRes = await request.post("/api/pipelines", {
      data: { name: "HEL-588 Truncation Pipeline", roots: [{ sourceId: source.id }] },
      headers: { [CSRF_HEADER]: "1" },
    });
    const pipeline = (await pipelineRes.json()) as { id: string };

    const chartOutputRes = await request.post(`/api/pipelines/${pipeline.id}/outputs`, {
      data: {
        kind: "chart",
        name: "HEL-588 Truncation Chart",
        config: { chartType: "pie", fieldMapping: { xAxis: "region", yAxis: "revenue" } },
      },
      headers: { [CSRF_HEADER]: "1" },
    });
    const chartOutput = (await chartOutputRes.json()) as { id: string };
    const tableOutputRes = await request.post(`/api/pipelines/${pipeline.id}/outputs`, {
      data: {
        kind: "table",
        name: "HEL-588 Truncation Table",
        config: { fieldMapping: {}, columnOrder: ["region", "revenue"] },
      },
      headers: { [CSRF_HEADER]: "1" },
    });
    const tableOutput = (await tableOutputRes.json()) as { id: string };

    await request.post(`/api/pipelines/${pipeline.id}/run`, { headers: { [CSRF_HEADER]: "1" } });
    for (const outputId of [chartOutput.id, tableOutput.id]) {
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

    const chartPanelTitle = "HEL-588 Truncation Chart Panel";
    const tablePanelTitle = "HEL-588 Truncation Table Panel";
    const chartPanelRes = await request.post("/api/panels", {
      data: {
        dashboardId: dashboard.id,
        title: chartPanelTitle,
        type: "output",
        config: { outputId: chartOutput.id },
      },
      headers: { [CSRF_HEADER]: "1" },
    });
    const chartPanel = (await chartPanelRes.json()) as { id: string };
    await request.patch(`/api/panels/${chartPanel.id}`, {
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
    const tablePanelRes = await request.post("/api/panels", {
      data: {
        dashboardId: dashboard.id,
        title: tablePanelTitle,
        type: "output",
        config: { outputId: tableOutput.id },
      },
      headers: { [CSRF_HEADER]: "1" },
    });
    const tablePanel = (await tablePanelRes.json()) as { id: string };
    await request.post(`/api/dashboards/${dashboard.id}/auto-layout`, {
      data: {
        items: [
          { panelId: chartPanel.id, w: 5, h: 5 },
          { panelId: tablePanel.id, w: 5, h: 5 },
        ],
      },
      headers: { [CSRF_HEADER]: "1" },
    });

    await page.goto("/dashboards");

    const chartCard = page
      .locator(".panel-grid-card")
      .filter({ has: page.getByRole("heading", { name: chartPanelTitle }) });
    const tableCard = page
      .locator(".panel-grid-card")
      .filter({ has: page.getByRole("heading", { name: tablePanelTitle }) });
    await expect(chartCard).toBeVisible();
    await expect(tableCard).toBeVisible();

    await clickPieChart(chartCard, page);
    const inspectDialog = page.getByRole("dialog", { name: `Inspect ${chartPanelTitle}` });
    await expect(inspectDialog).toBeVisible();
    const filterButton = inspectDialog.getByRole("button", {
      name: /^Filter dashboard by region = /,
    });
    const filterButtonText = (await filterButton.textContent()) ?? "";
    // Only "East" is reliably reachable by a pixel-scan click here (150
    // rows dominate the pie); assert the click landed on it rather than
    // guessing — if it didn't, this test's own setup assumption is wrong,
    // not the feature under test.
    expect(filterButtonText).toContain("East");
    await filterButton.click();

    // HEL-1191: the cross-filter is now a SERVER-side `eq` on the Output read, so the panel
    // reports the WHOLE-Output match (150 East rows of 210), not the loaded-window subset. The
    // old assertion ("150 of 200 loaded rows match.") described the client-side loaded-rows
    // narrowing, which no longer runs for this panel (the Output's `region` column has
    // `eq` in its filter capabilities); the loaded-scope disclosure is now fallback-only.
    // What must still agree: the rendered grid, the announced count, and "no partial-window
    // claim" - all 150 rows are present, no West row, no loaded-rows disclosure, no Load more
    // (hasMore describes the filtered set: 150 < one page).
    await expect(tableCard.getByRole("cell", { name: "East", exact: true })).toHaveCount(150);
    await expect(tableCard.getByRole("cell", { name: "West", exact: true })).toHaveCount(0);
    await expect(tableCard).toContainText("150 results match the dashboard filter, region = East.");
    await expect(tableCard).not.toContainText("loaded rows match");
    await expect(tableCard.getByRole("button", { name: /load more/i })).toHaveCount(0);

    await page.screenshot({
      path: evidencePath("HEL-588", "truncation-disclosure-matches-grid.png"),
    });

    // skeptic-final-1.md CR1/CR3 — the Fullscreen overlay must agree with the grid card for the
    // SAME panel/filter state. HEL-1191: on the server path that means the same 150 rows and NO
    // loaded-rows disclosure at all (the old "150 of 200 loaded rows match." / never "150 of
    // 150" pair guarded the client-side denominator, which no longer exists on this path).
    await tableCard.getByRole("button", { name: `Fullscreen ${tablePanelTitle}` }).click();
    const fullscreenDialog = page.getByRole("dialog", { name: `${tablePanelTitle} fullscreen` });
    await expect(fullscreenDialog).toBeVisible();
    await expect(fullscreenDialog.getByRole("cell", { name: "East", exact: true })).toHaveCount(
      150,
    );
    await expect(fullscreenDialog.getByRole("cell", { name: "West", exact: true })).toHaveCount(0);
    await expect(fullscreenDialog).not.toContainText("loaded rows match");

    await page.screenshot({
      path: evidencePath("HEL-588", "fullscreen-truncation-disclosure-matches-grid.png"),
    });
  });
});
