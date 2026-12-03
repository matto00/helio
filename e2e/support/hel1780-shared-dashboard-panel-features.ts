import {
  expect,
  type APIRequestContext,
  type Browser,
  type BrowserContext,
  type Page,
} from "@playwright/test";

import { currentUserId, registerUser, type Credentials } from "./auth";
import { setUserTierForTest } from "./historySeed";
import { seedInsightRender } from "./insightSeed";

// The seeded world of hel1780-shared-dashboard-panel-features.spec.ts (HEL-1780): the actors, the owner's shared
// dashboard with its four panels, the dashboard-only grants and the two grantee-owned dashboards. The spec's
// `beforeAll` calls `seedSharedWorld` once per worker and destructures the result into its module-level lets.

const CSRF = { "X-Helio-Requested-With": "1" };
const DEV_PORT = process.env.DEV_PORT ?? "5173";
export const BASE_URL = `http://localhost:${DEV_PORT}`;
const RUN = Date.now();

export const NAMES = {
  shared: `HEL1780 shared board ${RUN}`,
  table: `HEL1780 table ${RUN}`,
  chart: `HEL1780 chart ${RUN}`,
  metric: `HEL1780 metric ${RUN}`,
  insight: `HEL1780 insight ${RUN}`,
  viewerOwn: `HEL1780 viewer own ${RUN}`,
  dualOwn: `HEL1780 dual own ${RUN}`,
};
export const REGIONS = ["East", "West", "North"];
export const TOTAL_ROWS = 250;
export const LOADED_ROWS = 200;

export interface Actor {
  context: BrowserContext;
  page: Page;
  id: string;
  credentials: Credentials;
}

async function newActor(browser: Browser, label: string): Promise<Actor> {
  const context = await browser.newContext({ baseURL: BASE_URL });
  const credentials = await registerUser(context.request, {
    prefix: "hel1780",
    label,
    displayName: "HEL1780",
  });
  const id = await currentUserId(context.request);
  return { context, page: await context.newPage(), id, credentials };
}

async function postJson<T>(
  request: APIRequestContext,
  url: string,
  data: unknown,
  status: number,
): Promise<T> {
  const res = await request.post(url, { data, headers: CSRF });
  expect(res.status(), `${url}: ${await res.text()}`).toBe(status);
  return (await res.json()) as T;
}

export interface SharedWorld {
  owner: Actor;
  viewer: Actor;
  editor: Actor;
  dual: Actor;
  sharedId: string;
  tablePanelId: string;
  ownerId: string;
}

export async function seedSharedWorld(browser: Browser): Promise<SharedWorld> {
  const owner = await newActor(browser, "owner");
  const viewer = await newActor(browser, "viewer");
  const editor = await newActor(browser, "editor");
  const dual = await newActor(browser, "dual");
  const ownerId = owner.id;
  // An insight Output needs a beta/owner pipeline owner (the public API cannot change a tier).
  setUserTierForTest(owner.id, "beta");
  const api = owner.context.request;

  const rows = (amountBase: number) =>
    Array.from({ length: TOTAL_ROWS }, (_, i) => [
      REGIONS[i % 3],
      `team-${i % 2 === 0 ? "a" : "b"}`,
      amountBase + i,
    ]);
  const source = await postJson<{ id: string }>(
    api,
    "/api/data-sources",
    {
      name: `HEL1780 source ${RUN}`,
      type: "static",
      columns: [
        { name: "region", type: "string", required: true },
        { name: "team", type: "string", required: true },
        { name: "amount", type: "integer", required: true },
      ],
      rows: rows(1000),
    },
    201,
  );
  const pipeline = await postJson<{ id: string }>(
    api,
    "/api/pipelines",
    { name: `HEL1780 pipeline ${RUN}`, roots: [{ sourceId: source.id }] },
    201,
  );
  const mk = (body: unknown) =>
    postJson<{ id: string }>(api, `/api/pipelines/${pipeline.id}/outputs`, body, 201);
  const table = await mk({
    kind: "table",
    name: "HEL1780 table out",
    config: { fieldMapping: {}, columnOrder: ["region", "team", "amount"] },
  });
  const chart = await mk({
    kind: "chart",
    name: "HEL1780 chart out",
    config: { chartType: "pie", fieldMapping: { xAxis: "region", yAxis: "amount" } },
  });
  const metric = await mk({
    kind: "metric",
    name: "HEL1780 metric out",
    config: {
      fieldMapping: {},
      aggregation: { value: "amount", agg: "sum" },
      format: "integer",
      compare: "previous_run",
    },
  });
  const insight = await mk({ kind: "insight", name: "HEL1780 insight out", config: {} });

  const run = async () => {
    const res = await api.post(`/api/pipelines/${pipeline.id}/run`, { data: {}, headers: CSRF });
    expect(res.status(), await res.text()).toBe(200);
  };
  await run();
  const put = await api.put(`/api/data-sources/${source.id}/rows`, {
    data: { rows: rows(2000) },
    headers: CSRF,
  });
  expect(put.status(), await put.text()).toBe(200);
  await run(); // two runs: the metric has a previous run to compare with and a sparkline
  await expect
    .poll(
      async () => {
        const res = await api.get(`/api/outputs/${table.id}/rows`);
        return res.status() === 200 ? ((await res.json()) as { total: number }).total : -1;
      },
      { timeout: 30_000 },
    )
    .toBe(TOTAL_ROWS);

  const dash = await postJson<{ id: string }>(api, "/api/dashboards", { name: NAMES.shared }, 201);
  const sharedId = dash.id;
  const panel = (title: string, outputId: string, controls?: unknown[]) =>
    postJson<{ id: string }>(
      api,
      "/api/panels",
      {
        dashboardId: sharedId,
        title,
        type: "output",
        config: controls ? { outputId, controls } : { outputId },
      },
      201,
    );
  // The ONE control is on `team`: `amount` and `region` are NOT control columns (client-side sort/filter/cross-filter).
  const tablePanel = await panel(NAMES.table, table.id, [
    { id: "team-ctl", kind: "dropdown", column: "team", label: "Team" },
  ]);
  const tablePanelId = tablePanel.id;
  const chartPanel = await panel(NAMES.chart, chart.id);
  const metricPanel = await panel(NAMES.metric, metric.id);
  const insightPanel = await panel(NAMES.insight, insight.id);
  await postJson(
    api,
    `/api/dashboards/${sharedId}/auto-layout`,
    {
      items: [
        { panelId: tablePanel.id, w: 6, h: 6 },
        { panelId: chartPanel.id, w: 5, h: 5 },
        { panelId: metricPanel.id, w: 4, h: 3 },
        { panelId: insightPanel.id, w: 6, h: 4 },
      ],
    },
    200,
  );
  seedInsightRender({
    insightOutputId: insight.id,
    pipelineId: pipeline.id,
    userId: owner.id,
    markdown: "Orders hold three regions [c1].",
    citations: [{ id: "c1", outputId: table.id, field: "region", number: 3 }],
  });

  // Dashboard-only grants through the real route, with an explicit granteeId.
  for (const [who, role] of [
    [viewer, "viewer"],
    [editor, "editor"],
    [dual, "viewer"],
  ] as const) {
    await postJson(
      api,
      `/api/dashboards/${sharedId}/permissions`,
      { granteeId: who.id, role },
      201,
    );
  }
  // The dual user ALSO holds a pipeline grant (S2: the dashboard role decides on a non-owned dashboard).
  await postJson(
    api,
    `/api/pipelines/${pipeline.id}/permissions`,
    { granteeId: dual.id, role: "editor" },
    201,
  );

  // The viewer and the dual user each own one dashboard binding an Output of their OWN (different from the shared ones),
  // so a switch shared -> owned -> shared can attribute every request unambiguously.
  for (const [who, name] of [
    [viewer, NAMES.viewerOwn],
    [dual, NAMES.dualOwn],
  ] as const) {
    const wapi = who.context.request;
    const wsource = await postJson<{ id: string }>(
      wapi,
      "/api/data-sources",
      {
        name: `HEL1780 own source ${who.id}`,
        type: "static",
        columns: [{ name: "city", type: "string", required: true }],
        rows: [["Oslo"]],
      },
      201,
    );
    const wpipe = await postJson<{ id: string }>(
      wapi,
      "/api/pipelines",
      { name: `HEL1780 own pipeline ${who.id}`, roots: [{ sourceId: wsource.id }] },
      201,
    );
    const wout = await postJson<{ id: string }>(
      wapi,
      `/api/pipelines/${wpipe.id}/outputs`,
      { kind: "table", name: "HEL1780 own table", config: {} },
      201,
    );
    const wrun = await wapi.post(`/api/pipelines/${wpipe.id}/run`, { data: {}, headers: CSRF });
    expect(wrun.status(), await wrun.text()).toBe(200);
    const wdash = await postJson<{ id: string }>(wapi, "/api/dashboards", { name }, 201);
    await postJson(
      wapi,
      "/api/panels",
      {
        dashboardId: wdash.id,
        title: `${name} panel`,
        type: "output",
        config: { outputId: wout.id },
      },
      201,
    );
  }
  return { owner, viewer, editor, dual, sharedId, tablePanelId, ownerId };
}
