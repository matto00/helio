// HEL-2172 -- a dashboard opened earlier must show an Output's saved settings. Seeding, reading and writing helpers for
// the e2e specs (`hel2172-*.spec.ts`): a chart Output whose annotation is the visible note, a metric Output whose format is
// the visible value, and the ways an Output can change (this tab's own editor, a second tab, another person, an agent).
// The pipeline draft save and its Undo are driven by the steps inside `hel2172-warm-output-settings-draft.spec.ts` itself.
import { expect, type APIRequestContext, type Locator, type Page } from "@playwright/test";

import { CSRF_HEADER } from "./auth";
import { warmEntryCount } from "./hel1575-dashboard-tabs";
import { waitForPanelGrid } from "./panelGridReady";

export const OLD = "Old note";
export const NEW = "New note";
export const AUTH = { prefix: "hel2172", displayName: "HEL-2172", isolate: true } as const;

const HEADERS = { [CSRF_HEADER]: "1" };

export async function post<T>(request: APIRequestContext, url: string, data: unknown): Promise<T> {
  const res = await request.post(url, { data, headers: HEADERS });
  expect(res.status(), `${url} ${await res.text()}`).toBeLessThan(300);
  return (await res.json()) as T;
}

export async function patch<T>(request: APIRequestContext, url: string, data: unknown): Promise<T> {
  const res = await request.patch(url, { data, headers: HEADERS });
  expect(res.status(), `${url} ${await res.text()}`).toBeLessThan(300);
  return (await res.json()) as T;
}

export interface Board {
  pipelineId: string;
  /** The chart Output (annotation OLD) and the metric Output (format integer). */
  chartId: string;
  metricId: string;
  /** A (shows both Outputs), B (an unrelated table, opened after A so A's copy is stored), C (one unrelated table). */
  a: string;
  b: string;
  c: string;
}

export const CHART_CONFIG = {
  fieldMapping: { xAxis: "region", yAxis: "amount" },
  chartType: "bar",
  annotation: OLD,
};
export const METRIC_CONFIG = {
  fieldMapping: {},
  aggregation: { value: "amount", agg: "sum" },
  format: "integer",
};

/** The viewing user (already registered, signed in on `request`) gets a pipeline with a chart and a metric Output, and
 *  three dashboards: A shows both, B and C show a table of their own (C's Output is never edited). */
export async function seedBoard(
  request: APIRequestContext,
  options: { withFilterStep?: boolean } = {},
): Promise<Board> {
  const source = await post<{ id: string }>(request, "/api/data-sources", {
    name: "hel2172 source",
    type: "static",
    columns: [
      { name: "region", type: "string", required: true },
      { name: "amount", type: "integer", required: true },
    ],
    rows: [
      ["East", 1000],
      ["West", 75],
    ],
  });
  const pipeline = await post<{ id: string }>(request, "/api/pipelines", {
    name: "hel2172 pipeline",
    roots: [{ sourceId: source.id }],
  });
  // A pipeline draft is opened by editing a step, so the draft cases seed one filter step (it keeps every row; the Outputs stay
  // on the root).
  if (options.withFilterStep) {
    await post(request, `/api/pipelines/${pipeline.id}/steps`, {
      type: "filter",
      config: { combinator: "and", conditions: [{ field: "amount", operator: ">=", value: "0" }] },
    });
  }
  const output = (kind: string, name: string, config: unknown) =>
    post<{ id: string }>(request, `/api/pipelines/${pipeline.id}/outputs`, { kind, name, config });
  const chart = await output("chart", "Sales chart", CHART_CONFIG);
  const metric = await output("metric", "Sales total", METRIC_CONFIG);
  const tableB = await output("table", "Table B", {});
  const tableC = await output("table", "Table C", {});
  await post(request, `/api/pipelines/${pipeline.id}/run`, {});
  const dashboard = async (name: string, panels: [string, string][]) => {
    const dash = await post<{ id: string }>(request, "/api/dashboards", { name });
    const made: { id: string }[] = [];
    for (const [title, outputId] of panels) {
      made.push(
        await post<{ id: string }>(request, "/api/panels", {
          dashboardId: dash.id,
          title,
          type: "output",
          config: { outputId },
        }),
      );
    }
    await post(request, `/api/dashboards/${dash.id}/auto-layout`, {
      items: made.map((p) => ({ panelId: p.id, w: 6, h: 6 })),
    });
    return dash.id;
  };
  return {
    pipelineId: pipeline.id,
    chartId: chart.id,
    metricId: metric.id,
    a: await dashboard("HEL-2172 A", [
      ["Sales", chart.id],
      ["Total", metric.id],
    ]),
    b: await dashboard("HEL-2172 B", [["Table B panel", tableB.id]]),
    c: await dashboard("HEL-2172 C", [["Table C panel", tableC.id]]),
  };
}

/** The "Sales" chart card on a dashboard. */
export const salesPanel = (page: Page): Locator =>
  page.locator(".react-grid-item").filter({ hasText: "Sales" }).first();
/** The "Total" metric card on a dashboard. */
export const totalPanel = (page: Page): Locator =>
  page.locator(".react-grid-item").filter({ hasText: "Total" }).first();

export async function showsNote(page: Page, note: string, timeout = 15_000): Promise<void> {
  const other = note === OLD ? NEW : OLD;
  await expect(salesPanel(page)).toContainText(note, { timeout });
  await expect(salesPanel(page)).not.toContainText(other);
}

/** The metric card shows the value in the given format ("1,075" integer, "$1,075.00" currency). */
export async function showsTotal(page: Page, value: string, timeout = 15_000): Promise<void> {
  await expect(totalPanel(page)).toContainText(value, { timeout });
}

/** A full page load of dashboard `id` (the address bar). */
export async function load(page: Page, board: Board, id: string): Promise<void> {
  const panels = id === board.a ? 2 : 1;
  await page.goto(`/dashboards/${id}`);
  await waitForPanelGrid(page, panels);
}

/** Opens `/dashboards/:a` then `/dashboards/:b` and waits until both copies are in the browser store. */
export async function openAThenB(page: Page, board: Board): Promise<void> {
  await load(page, board, board.a);
  await showsNote(page, OLD);
  await expectStored(page, 1);
  await load(page, board, board.b);
  await expectStored(page, 2);
}

/** Waits until the browser store holds at least `count` copies (the write is debounced). */
export async function expectStored(page: Page, count: number): Promise<void> {
  await expect
    .poll(() => warmEntryCount(page), { timeout: 20_000, message: "stored warm copies" })
    .toBeGreaterThanOrEqual(count);
}

/** An in-app (client-side) navigation: the store and the loaded dashboard survive it. */
export async function clientNavigate(page: Page, path: string): Promise<void> {
  await page.evaluate((to) => {
    window.history.pushState({}, "", to);
    window.dispatchEvent(new PopStateEvent("popstate"));
  }, path);
}

/** The ordinary Output save in this tab: the pipeline page's Output editor, annotation changed to `note`. */
export async function saveNoteInEditor(
  page: Page,
  pipelineId: string,
  note: string,
  outputName = "Sales chart",
): Promise<void> {
  await clientNavigate(page, `/pipelines/${pipelineId}`);
  await page.getByRole("button", { name: `Open ${outputName} output` }).click();
  const sheet = page.getByRole("dialog", { name: /^(New output|Edit )/ });
  await expect(sheet.getByLabel("Name")).toBeVisible();
  const saved = page.waitForResponse(
    (r) => r.request().method() === "PATCH" && /\/api\/outputs\/[^/]+$/.test(r.url()),
  );
  await sheet.getByRole("textbox", { name: "Annotation text" }).fill(note);
  await sheet.getByRole("button", { name: /^Save/ }).click();
  expect((await saved).status()).toBe(200);
  await expect(sheet).toHaveCount(0);
}

/** A change made by someone else: PATCH from the given request context (another tab, another person, an agent). */
export async function patchNote(
  request: APIRequestContext,
  outputId: string,
  note: string,
): Promise<void> {
  await patch(request, `/api/outputs/${outputId}`, {
    config: { ...CHART_CONFIG, annotation: note },
  });
}

/** An agent's applied patch set that changes the chart Output's note (`/api/patch-sets/apply`). */
export async function applyNotePatchSet(
  request: APIRequestContext,
  outputId: string,
  note: string,
): Promise<void> {
  await post(request, "/api/patch-sets/apply", {
    edits: [
      {
        target: { kind: "output", id: outputId },
        op: "update",
        patch: { config: { ...CHART_CONFIG, annotation: note } },
      },
    ],
  });
}

/** `/api` requests whose path matches, recorded from now on (one `GET <path>` entry each). */
export function recorder(page: Page) {
  const log: string[] = [];
  page.on("request", (r) => {
    const url = new URL(r.url());
    if (url.pathname.startsWith("/api/")) log.push(`${r.method()} ${url.pathname}`);
  });
  return {
    mark: () => log.length,
    since: (from: number, re: RegExp) => log.slice(from).filter((c) => re.test(c)),
  };
}

export const PANEL_LIST = /^GET \/api\/dashboards\/[^/]+\/panels$/;
export const OUTPUT_META = /^GET \/api\/outputs\/[^/]+$/;
