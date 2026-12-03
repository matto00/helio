import { expect, test, type Locator, type Page } from "@playwright/test";

import { evidencePath } from "./support/evidencePath";
import {
  BASE_URL,
  LOADED_ROWS,
  NAMES,
  REGIONS,
  TOTAL_ROWS,
  seedSharedWorld,
  type Actor,
} from "./support/hel1780-shared-dashboard-panel-features";

// HEL-1780 (child 2 of HEL-1773) -- a dashboard GRANTEE (viewer, editor, and a user who also holds a pipeline grant)
// gets the panel features that the per-panel routes can serve, on a dashboard they do not own:
//   * viewer controls (dropdown options via distinct-values) and the rows they filter;
//   * table sort: on the panel's own control column it goes to the server (the request carries `sort`), on any other
//     column it orders the LOADED rows in the browser (no request names the column) with the loaded-scope disclosure;
//   * cross-filter on a dimension the table does not control: client-fallback, no request carries the dimension;
//   * the metric's compare sparkline (history), the insight body with its citation chip and no Refresh button,
//     provenance, and the detail modal's controls and provenance.
// INVARIANT (every test): no request to /api/outputs or /api/pipelines, no /api 4xx/5xx, no console error. The grants
// are dashboard-only (the dual user also holds a pipeline grant, on a pipeline of its own that backs none of the shared
// panels' attribution), and dev's superuser connection hides what RLS would refuse -- so the proof here is the REQUESTS;
// the RLS proof is the helio_app run recorded with the backend spec.
// Insight renders are rows inserted directly (support/insightSeed.ts): no model is ever called (ANTHROPIC_API_KEY empty).

/** Everything a non-owner's window must NOT contain, plus the per-panel rows requests (to assert what they carry). */
function watchNetwork(page: Page) {
  const outputRoutes: string[] = [];
  const badResponses: string[] = [];
  const consoleErrors: string[] = [];
  const rowsRequests: URL[] = [];
  const onRequest = (request: { url(): string; method(): string }) => {
    const url = new URL(request.url());
    if (/^\/api\/(outputs|pipelines)(\/|$)/.test(url.pathname)) {
      outputRoutes.push(`${request.method()} ${url.pathname}`);
    }
    if (/^\/api\/dashboards\/[^/]+\/panels\/[^/]+\/rows$/.test(url.pathname))
      rowsRequests.push(url);
  };
  const onResponse = (response: {
    url(): string;
    status(): number;
    request(): { method(): string };
  }) => {
    const { pathname } = new URL(response.url());
    if (pathname.startsWith("/api/") && response.status() >= 400) {
      badResponses.push(`${response.status()} ${response.request().method()} ${pathname}`);
    }
  };
  const onConsole = (message: { type(): string; text(): string }) => {
    if (message.type() === "error") consoleErrors.push(message.text());
  };
  page.on("request", onRequest);
  page.on("response", onResponse);
  page.on("console", onConsole);
  return {
    rowsRequests,
    stop() {
      page.off("request", onRequest);
      page.off("response", onResponse);
      page.off("console", onConsole);
      return { outputRoutes, badResponses, consoleErrors, rowsRequests };
    },
  };
}

function expectInvariant(seen: ReturnType<ReturnType<typeof watchNetwork>["stop"]>): void {
  expect(seen.outputRoutes, "requests to /api/outputs or /api/pipelines").toEqual([]);
  expect(seen.badResponses, "/api responses that are errors").toEqual([]);
  expect(seen.consoleErrors, "console errors").toEqual([]);
}

let owner: Actor;
let viewer: Actor;
let editor: Actor;
let dual: Actor;
let sharedId: string;
let tablePanelId: string;
let ownerId: string;

test.describe("HEL-1780 grantees get panel features through per-panel routes", () => {
  test.beforeAll(async ({ browser }) => {
    ({ owner, viewer, editor, dual, sharedId, tablePanelId, ownerId } =
      await seedSharedWorld(browser));
  });

  test.afterAll(async () => {
    for (const a of [owner, viewer, editor, dual]) await a?.context.close();
  });

  const card = (page: Page, title: string): Locator =>
    page
      .locator("article.panel-grid-card")
      .filter({ has: page.getByRole("heading", { name: title }) });
  const cell = (scope: Page | Locator, text: string) =>
    scope.getByRole("cell", { name: text, exact: true });

  async function openShared(page: Page): Promise<void> {
    await page.goto(`/dashboards/${sharedId}`);
    await expect(page.getByText("Dashboard not found")).toHaveCount(0);
    await expect(card(page, NAMES.table)).toBeVisible();
    await expect(cell(card(page, NAMES.table), "East").first()).toBeVisible();
  }

  /** The whole feature pass on the shared dashboard, as any grantee. `phone` skips the pointer-only canvas click. */
  async function featurePass(actor: Actor, opts: { phone?: boolean } = {}): Promise<void> {
    const { page } = actor;
    test.setTimeout(150_000);
    const watch = watchNetwork(page);
    const distinct = page
      .waitForResponse(
        (r) => /\/panels\/[^/]+\/distinct-values/.test(r.url()) && r.status() === 200,
        { timeout: 10_000 },
      )
      .catch(() => null);
    await openShared(page);
    const table = card(page, NAMES.table);

    // 1. Controls: the dropdown's options come from the per-panel distinct-values route; choosing one filters on the server.
    const team = table.getByRole("combobox", { name: "Team" });
    await expect(team).toBeVisible();
    expect(await distinct, "the per-panel distinct-values route answered 200").not.toBeNull();
    await team.click();
    await expect(page.getByRole("option", { name: "team-a" })).toBeVisible();
    await expect(page.getByRole("option", { name: "team-b" })).toBeVisible();
    await page.getByRole("option", { name: "team-b" }).click();
    await expect(table.getByRole("cell", { name: "team-a", exact: true })).toHaveCount(0);
    await expect(cell(table, "team-b").first()).toBeVisible();
    expect(
      watch.rowsRequests.some((u) => (u.searchParams.get("filter") ?? "").includes("team-b")),
      "the control selection went to the per-panel rows route",
    ).toBe(true);
    await team.click();
    await page.getByRole("option", { name: "All" }).click();
    await expect(cell(table, "team-a").first()).toBeVisible();

    // 2. Sort on a NON-control column: the loaded rows are ordered in the browser, no request names `amount`, and the
    //    disclosure says it covers only the loaded rows.
    const mark = watch.rowsRequests.length;
    await table.getByRole("button", { name: "amount", exact: true }).click();
    await expect(
      table.getByText(`Sorted within the ${LOADED_ROWS} loaded rows of ${TOTAL_ROWS}.`),
    ).toBeVisible();
    await page.waitForTimeout(600); // past the sort debounce: a (wrong) dispatch would have gone out by now
    for (const u of watch.rowsRequests.slice(mark)) {
      expect(
        `${u.searchParams.get("sort") ?? ""}${u.searchParams.get("filter") ?? ""}`,
      ).not.toContain("amount");
    }
    expect(watch.rowsRequests.length, "a client-only sort sends no request").toBe(mark);

    // 3. Sort (from the client-sorted window: the server part changes, so this one dispatches) on the CONTROL column: the server orders it (the request carries `sort=team:`).
    const before = watch.rowsRequests.length;
    await table.getByRole("button", { name: "team", exact: true }).click();
    await expect
      .poll(() =>
        watch.rowsRequests
          .slice(before)
          .some((u) => (u.searchParams.get("sort") ?? "").startsWith("team:")),
      )
      .toBe(true);

    // 3b. R4 client-side filtering over the loaded rows: a quick search (the route refuses `quick` with 400) and a filter on a
    //     non-control column send NO request, and the table says the result covers only the loaded rows.
    const filterMark = watch.rowsRequests.length;
    const quietFor = async () => {
      await page.waitForTimeout(600); // past the refetch debounce: a (wrong) dispatch would have gone out by now
      expect(watch.rowsRequests.length, "a client-side filter sends no request").toBe(filterMark);
    };
    await table.getByRole("button", { name: "Filters" }).click();
    const quick = table.getByRole("textbox", { name: "Quick filter across all columns" });
    await quick.fill("East");
    await expect(
      table.getByText(`Filtered within the ${LOADED_ROWS} loaded rows of ${TOTAL_ROWS}.`),
    ).toBeVisible();
    await expect(table.getByRole("cell", { name: "West", exact: true })).toHaveCount(0);
    await expect(cell(table, "East").first()).toBeVisible();
    await quietFor();
    await quick.fill("zzz-no-match");
    await expect(
      table.getByText(
        `No loaded rows match your filter. Only ${LOADED_ROWS} of ${TOTAL_ROWS} rows were searched.`,
      ),
    ).toBeVisible();
    await quietFor();
    await quick.fill("");
    const amountFilter = table.getByRole("textbox", { name: "Filter column amount" });
    await amountFilter.fill("2001");
    await expect(
      table.getByText(`Filtered within the ${LOADED_ROWS} loaded rows of ${TOTAL_ROWS}.`),
    ).toBeVisible();
    await quietFor();
    await amountFilter.fill("");
    await expect(table.getByText(/loaded rows of/)).toHaveCount(0);
    await table.getByRole("button", { name: "Filters" }).click();

    // 4. Compare sparkline (per-panel history), insight body (stored render, chip, no Refresh), non-insight Refresh.
    const metric = card(page, NAMES.metric);
    await expect(metric.getByRole("img", { name: /Trend over \d+ data points/ })).toBeVisible();
    const insight = card(page, NAMES.insight);
    await expect(insight.getByText(/Orders hold three regions/)).toBeVisible();
    await expect(insight.getByRole("button", { name: /^Source: / })).toHaveCount(1);
    await expect(insight.getByText("Not available on shared dashboards yet")).toHaveCount(0);
    await expect(insight.getByRole("button", { name: `Refresh ${NAMES.insight}` })).toHaveCount(0);
    await expect(metric.getByRole("button", { name: `Refresh ${NAMES.metric}` })).toBeVisible();
    await expect(table.getByRole("button", { name: `Refresh ${NAMES.table}` })).toBeVisible();

    // 5. Provenance (per-panel route), on a card and on the insight's citation chip.
    await expect(table.getByRole("button", { name: "Data provenance" })).toBeVisible();
    await table.getByRole("button", { name: "Data provenance" }).click();
    await expect(page.getByRole("dialog", { name: /Data provenance/ })).toBeVisible();
    await page.keyboard.press("Escape");
    await expect(page.getByRole("dialog", { name: /Data provenance/ })).toHaveCount(0);

    // 6. Cross-filter from the chart on `region`, which the table does NOT control: the table narrows its LOADED rows
    //    in the browser. No rows request carries `region`.
    if (!opts.phone) {
      const chart = card(page, NAMES.chart);
      const canvas = chart.locator(".chart-panel__canvas canvas").first();
      await expect(canvas).toBeVisible();
      await canvas.scrollIntoViewIfNeeded();
      await page.waitForTimeout(1500); // the pie's entrance animation
      const box = await canvas.boundingBox();
      if (!box) throw new Error("chart canvas has no bounding box");
      const crossMark = watch.rowsRequests.length;
      await page.mouse.click(
        box.x + box.width / 2,
        box.y + box.height / 2 - Math.min(box.width, box.height) * 0.2,
      );
      const inspect = page.getByRole("dialog", { name: `Inspect ${NAMES.chart}` });
      await expect(inspect).toBeVisible();
      const filterButton = inspect.getByRole("button", { name: /^Filter dashboard by region = / });
      const label = (await filterButton.textContent()) ?? "";
      const matched = REGIONS.find((r) => label.includes(r))!;
      await filterButton.click();
      await expect(inspect).toBeHidden();
      for (const other of REGIONS.filter((r) => r !== matched)) {
        await expect(table.getByRole("cell", { name: other, exact: true })).toHaveCount(0);
      }
      await expect(cell(table, matched).first()).toBeVisible();
      for (const u of watch.rowsRequests.slice(crossMark)) {
        expect(
          `${u.searchParams.get("sort") ?? ""}${u.searchParams.get("filter") ?? ""}`,
        ).not.toContain("region");
      }
      await page
        .getByRole("status")
        .filter({ hasText: "Filtered by region" })
        .getByRole("button", { name: "Clear cross-filter" })
        .click();
    }

    // 7. The detail modal (view mode): the control bar and provenance, from per-panel routes.
    await table.click({ position: { x: 20, y: 60 } });
    const dialog = page.getByRole("dialog").last();
    await expect(dialog.getByRole("group", { name: "Panel controls" })).toBeVisible();
    await expect(dialog.getByRole("button", { name: "Data provenance" })).toBeVisible();
    await page.keyboard.press("Escape");

    expectInvariant(watch.stop());
  }

  test("viewer (dashboard-only): every feature through per-panel routes", async () => {
    await featurePass(viewer);
    await viewer.page.screenshot({ path: evidencePath("HEL-1780", "viewer-shared.png") });
  });

  test("viewer: the same dashboard on a phone", async () => {
    const context = await viewer.context.browser()!.newContext({
      baseURL: BASE_URL,
      viewport: { width: 390, height: 844 },
      storageState: await viewer.context.storageState(),
    });
    const page = await context.newPage();
    try {
      const watch = watchNetwork(page);
      await page.goto(`/dashboards/${sharedId}`);
      await expect(page.getByText(NAMES.table)).toBeVisible();
      await expect(cell(page, "East").first()).toBeVisible();
      await expect(page.getByRole("combobox", { name: "Team" })).toBeVisible();
      await expect(page.getByText(/Orders hold three regions/)).toBeVisible();
      await expect(page.getByRole("button", { name: `Refresh ${NAMES.insight}` })).toHaveCount(0);
      await expect(page.getByRole("img", { name: /Trend over \d+ data points/ })).toBeVisible();
      await expect(page.getByRole("button", { name: "Data provenance" }).first()).toBeVisible();
      await page.screenshot({ path: evidencePath("HEL-1780", "viewer-phone.png") });
      expectInvariant(watch.stop());
    } finally {
      await context.close();
    }
  });

  test("editor (dashboard-only): every feature, and the binding stays read-only", async () => {
    await featurePass(editor);
    const { page } = editor;
    const watch = watchNetwork(page);
    await page.getByRole("button", { name: `${NAMES.table} panel actions` }).click();
    await page.getByRole("menuitem", { name: "Customize" }).click();
    const dialog = page.getByRole("dialog");
    await expect(dialog).toBeVisible();
    if (await dialog.getByRole("button", { name: "Edit panel" }).isVisible()) {
      await dialog.getByRole("button", { name: "Edit panel" }).click();
    }
    await expect(dialog.getByText("Bound to an Output")).toBeVisible();
    await page.keyboard.press("Escape");
    expectInvariant(watch.stop());
    await page.screenshot({ path: evidencePath("HEL-1780", "editor-shared.png") });
  });

  test("dual-grant user (pipeline grant AND dashboard grant): per-panel routes on the shared dashboard", async () => {
    await featurePass(dual);
  });

  test("switch shared -> own -> shared: no request goes out under the wrong role", async () => {
    for (const [actor, ownName] of [
      [viewer, NAMES.viewerOwn],
      [dual, NAMES.dualOwn],
    ] as const) {
      const { page } = actor;
      await openShared(page);
      const watch = watchNetwork(page);
      await page.getByRole("button", { name: ownName, exact: true }).click();
      await expect(card(page, `${ownName} panel`)).toBeVisible();
      await expect(cell(card(page, `${ownName} panel`), "Oslo")).toBeVisible();
      await page.getByRole("button", { name: `${NAMES.shared} (Shared)` }).click();
      await expect(card(page, NAMES.table)).toBeVisible();
      await expect(cell(card(page, NAMES.table), "East").first()).toBeVisible();
      // The own dashboard's Output route IS legitimate for its owner; only the SHARED panels must never use one.
      const seen = watch.stop();
      expect(seen.badResponses, "/api responses that are errors").toEqual([]);
      expect(seen.consoleErrors, "console errors").toEqual([]);
      expect(
        seen.outputRoutes.filter((r) => r.includes(ownerId)),
        "owner id in an output route",
      ).toEqual([]);
      expect(await seedFreeOfSharedIds(actor, seen.outputRoutes)).toEqual([]);
    }
  });
});

/** The shared Outputs'/pipeline's ids as seen by the owner; any Output/pipeline route naming one is a misrouted request. */
async function seedFreeOfSharedIds(_actor: Actor, routes: string[]): Promise<string[]> {
  const ids = await sharedIds();
  return routes.filter((r) => ids.some((id) => r.includes(id)));
}

let cachedIds: string[] | null = null;
async function sharedIds(): Promise<string[]> {
  if (cachedIds) return cachedIds;
  const res = await owner.context.request.get(`/api/dashboards/${sharedId}/panels`);
  const panels = ((await res.json()) as { items: { config: { outputId?: string } }[] }).items;
  const outputIds = panels.map((p) => p.config.outputId).filter((x): x is string => !!x);
  const pipelines = new Set<string>();
  for (const id of outputIds) {
    const o = await owner.context.request.get(`/api/outputs/${id}`);
    pipelines.add(((await o.json()) as { pipelineId: string }).pipelineId);
  }
  cachedIds = [...outputIds, ...pipelines, tablePanelId].filter(Boolean);
  return cachedIds;
}
