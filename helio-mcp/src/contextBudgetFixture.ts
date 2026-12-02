/**
 * HEL-1619: a 55-pipeline fake Helio backend for `buildWorkspaceContext` request-budget tests.
 *
 * Served through a counting `fetch` so the REAL `HelioHttpClient` + `HelioApi` are exercised and
 * every HTTP request is counted (total, peak in flight, per normalized route). The same fixture
 * produced the committed golden (`__golden__/`) from the PRE-change `buildWorkspaceContext`, so it
 * must keep serving only routes the pre-change code knows, plus the new
 * `GET /api/pipelines/context-details` (answered per `contextDetails` mode).
 *
 * Coverage: branched / multi-root steps, runs with >= 2 assertion failures, a never-run pipeline,
 * a zero-step pipeline, an analyze failure (stepsError), Outputs with and without panels, and
 * panel controls.
 */

import { HelioApi } from "./helioApi.js";
import { HelioHttpClient } from "./httpClient.js";
import type { HelioConfig } from "./config.js";
import {
  MISSING_PIPELINE_INDEX,
  NEVER_RUN_INDEX,
  ANALYZE_FAILS_INDEX,
  PIPELINE_COUNT,
  OUTPUTS_PER_PIPELINE,
  DASHBOARD_ID,
  pid,
  branched,
  placedWith,
  outputId,
  stepsFor,
  historyFor,
  type ContextDetailsMode,
  type ContextAnalyzeMode,
} from "./contextBudgetFixtureData.js";

export {
  MISSING_PIPELINE_INDEX,
  NEVER_RUN_INDEX,
  ZERO_STEP_INDEX,
  ANALYZE_FAILS_INDEX,
  PIPELINE_COUNT,
  OUTPUTS_PER_PIPELINE,
  DASHBOARD_ID,
} from "./contextBudgetFixtureData.js";
export type { ContextDetailsMode, ContextAnalyzeMode } from "./contextBudgetFixtureData.js";

export interface RequestStats {
  total: number;
  peakInFlight: number;
  byRoute: Record<string, number>;
  /** every request path, in send order */
  paths: string[];
}

export interface Fixture {
  api: HelioApi;
  fetchImpl: (url: string) => Promise<Response>;
  stats: () => RequestStats;
  /** stderr lines the HelioHttpClient/context warned */
  warnings: string[];
}

function json(status: number, body: unknown): Response {
  return {
    status,
    statusText: status === 200 ? "OK" : String(status),
    ok: status >= 200 && status < 300,
    headers: { get: () => null },
    json: async () => body,
    text: async () => (body === undefined ? "" : JSON.stringify(body)),
  } as unknown as Response;
}

const normalize = (p: string): string => p.replace(/\/(p|o|d|s|r)-[0-9a-z-]+/g, "/:id");

/** `contextDetailsBody` lets a test replace the served `context-details` body (e.g. a mutated key). */
export function createFixture(
  opts: {
    contextDetails?: ContextDetailsMode;
    omitPanelCount?: boolean;
    delayMs?: number;
    contextDetailsBody?: (items: unknown[]) => unknown;
    /** HEL-1625: how the analyze batch answers (default `serve`). */
    contextAnalyze?: ContextAnalyzeMode;
    /** HEL-1625: replace the served `context-analyze` items (e.g. a mutated key). */
    contextAnalyzeBody?: (items: unknown[]) => unknown;
    pipelines?: number;
    /** HEL-1625: only pipelines below this index have a placed Output (default: all). */
    placedBelow?: number;
  } = {},
): Fixture {
  const mode: ContextDetailsMode = opts.contextDetails ?? "serve";
  const analyzeMode: ContextAnalyzeMode = opts.contextAnalyze ?? "serve";
  const placed = placedWith(opts.placedBelow ?? Number.POSITIVE_INFINITY);
  const delayMs = opts.delayMs ?? 1;
  const P = opts.pipelines ?? PIPELINE_COUNT;
  const pipelines = Array.from({ length: P }, (_, i) => ({
    id: pid(i),
    name: `Pipeline ${i}`,
    roots: branched(i)
      ? [
          { id: `r-${i}-a`, sourceId: `src-${i % 5}`, name: "a" },
          { id: `r-${i}-b`, sourceId: `src-${(i + 1) % 5}`, name: "b" },
        ]
      : [{ id: `r-${i}-a`, sourceId: `src-${i % 5}`, name: "a" }],
    lastRunStatus: i === NEVER_RUN_INDEX ? null : "succeeded",
    lastRunAt: i === NEVER_RUN_INDEX ? null : "2026-10-02T10:00:05Z",
    lastRunRowCount: i === NEVER_RUN_INDEX ? null : 10,
    ...(i % 7 === 0 ? { tag: "demo" } : {}),
  }));
  const outputs = pipelines.flatMap((p, i) =>
    Array.from({ length: OUTPUTS_PER_PIPELINE }, (_, j) => {
      const hasStep = j === 1 && stepsFor(i).length > 0;
      return {
        id: outputId(i, j),
        pipelineId: p.id,
        ownerId: "u-1",
        name: `Out ${i}.${j}`,
        kind: j === 0 ? "table" : "metric",
        config: {},
        schema: [
          { name: "amount", type: "number" },
          { name: "label", type: "string" },
        ],
        createdAt: "2026-10-01T00:00:00Z",
        updatedAt: "2026-10-01T00:00:00Z",
        ...(hasStep ? { nodeStepId: `s-${i}-2` } : { rootId: `r-${i}-a` }),
        ...(opts.omitPanelCount ? {} : { panelCount: placed(i, j) ? 1 : 0 }),
      };
    }),
  );
  const snapshotPanels = pipelines
    .map((_, i) => i)
    .filter((i) => placed(i, 0))
    .map((i) => ({
      snapshotId: `snap-${i}`,
      id: `x-${i}`,
      title: `Panel ${i}`,
      type: "output",
      appearance: {},
      config:
        i % 2 === 0
          ? {
              controls: [
                { id: `c-${i}`, kind: "select", column: "label", label: `Label ${i}` },
                ...(i % 6 === 0
                  ? [
                      {
                        id: `c-${i}-b`,
                        kind: "range",
                        column: "amount",
                        label: "Amount",
                        orphaned: true,
                        defaultValue: 1,
                      },
                    ]
                  : []),
              ],
            }
          : {},
    }));
  const dashboardItems = [
    {
      id: DASHBOARD_ID,
      name: "Main",
      meta: { createdBy: "u-1", createdAt: "2026-10-01T00:00:00Z", lastUpdated: "x" },
      appearance: { background: "#000", gridBackground: "#111" },
      layout: {
        lg: snapshotPanels.map((p, k) => ({ panelId: p.id, x: k, y: 0, w: 1, h: 1 })),
        md: [],
        sm: [],
        xs: [],
      },
      layoutVersion: 1,
      ownerId: "u-1",
    },
  ];

  const detailsItems = pipelines.map((p, i) => {
    const history = historyFor(i);
    return {
      pipelineId: p.id,
      steps: stepsFor(i),
      ...(history[0] ? { latestRunAssertions: history[0].assertions } : {}),
    };
  });

  /** `GET /api/pipelines/:id/analyze` for a pipeline whose analysis succeeds. */
  const analyzeBodyFor = (i: number) => {
    const steps = stepsFor(i).map((s, k) => ({
      id: s.id,
      position: s.position,
      type: s.type,
      config: s.config,
      inputSchema: [],
      outputSchema:
        k % 2 === 0
          ? [
              { name: "amount", type: "float" },
              { name: "label", type: "string" },
            ]
          : [{ name: "amount", type: "float" }],
      validationError: i % 11 === 0 && k === 0 ? "bad config" : null,
    }));
    return {
      id: pid(i),
      name: `Pipeline ${i}`,
      sourceSchemas: [],
      steps,
      costVerdict: { verdict: "ok" },
      warnings: i % 13 === 0 && steps[0] ? [{ stepId: steps[0].id, code: "w", message: "hm" }] : [],
    };
  };
  /** The batch item for pipeline `i`, built FROM its fake `/analyze` body so the two cannot drift. */
  const analyzeItems = pipelines
    .map((_, i) => i)
    .filter((i) => i !== ANALYZE_FAILS_INDEX)
    .map((i) => {
      const body = analyzeBodyFor(i);
      return { pipelineId: body.id, steps: body.steps, warnings: body.warnings };
    });

  const byRoute: Record<string, number> = {};
  const paths: string[] = [];
  let total = 0;
  let inflight = 0;
  let peak = 0;

  const fetchImpl = async (url: string): Promise<Response> => {
    total++;
    inflight++;
    peak = Math.max(peak, inflight);
    await new Promise((r) => setTimeout(r, delayMs));
    inflight--;
    const u = new URL(url);
    const path = u.pathname;
    paths.push(path);
    const route = normalize(path);
    byRoute[route] = (byRoute[route] ?? 0) + 1;

    if (path === "/api/data-sources") {
      const items = [0, 1, 2, 3, 4].map((k) => ({
        id: `src-${k}`,
        name: `Source ${k}`,
        type: "csv",
        createdAt: "x",
        updatedAt: "x",
        inferredSchema: [
          { name: "amount", displayName: "Amount", dataType: "number", nullable: false },
          { name: "label", displayName: "Label", dataType: "string", nullable: true },
        ],
      }));
      return json(200, { items, total: items.length, offset: 0, limit: 200 });
    }
    if (path === "/api/dashboards") {
      return json(200, { items: dashboardItems, total: 1, offset: 0, limit: 200 });
    }
    if (path === "/api/pipelines") return json(200, pipelines);
    if (path === "/api/pipeline-shapes") {
      return json(200, [
        {
          id: "top-n",
          label: "Top N",
          description: "d",
          paramsSchema: [
            { name: "n", label: "N", dataType: "number", required: true, description: "how many" },
          ],
          outputContract: { rowCount: { kind: "at-most-param", paramName: "n" }, description: "o" },
        },
      ]);
    }
    if (path === "/api/outputs") {
      return json(200, { items: outputs, total: outputs.length, offset: 0, limit: 200 });
    }
    if (path === "/api/connectors") {
      return json(200, {
        items: [{ id: "c1", name: "C", kind: "rest", baseUrl: "https://x.test", pending: false }],
      });
    }
    if (path === "/api/preferences") return json(200, { extras: { tone: "terse" } });
    if (path === "/api/agent/memory") return json(200, []);

    if (path === "/api/pipelines/context-details") {
      if (mode === "404") return json(404, { message: "Not found" });
      if (mode === "500") return json(500, { message: "boom" });
      const items =
        mode === "missing-one"
          ? detailsItems.filter((_, i) => i !== MISSING_PIPELINE_INDEX)
          : detailsItems;
      return json(200, opts.contextDetailsBody ? opts.contextDetailsBody(items) : { items });
    }

    if (path === "/api/pipelines/context-analyze") {
      if (analyzeMode === "404") return json(404, { message: "Not found" });
      if (analyzeMode === "500") return json(500, { message: "boom" });
      if (analyzeMode === "malformed") return json(200, { results: analyzeItems });
      const items =
        analyzeMode === "missing-one"
          ? analyzeItems.filter((it) => it.pipelineId !== pid(MISSING_PIPELINE_INDEX))
          : analyzeItems;
      return json(200, opts.contextAnalyzeBody ? opts.contextAnalyzeBody(items) : { items });
    }

    const pm = /^\/api\/pipelines\/(p-\d+)(?:\/(analyze|steps|run-history))?$/.exec(path);
    if (pm) {
      const i = Number(pm[1]!.slice(2));
      const sub = pm[2];
      if (!sub) return json(200, pipelines[i]);
      if (sub === "steps") return json(200, stepsFor(i));
      if (sub === "run-history") return json(200, historyFor(i));
      if (i === ANALYZE_FAILS_INDEX) return json(400, { message: "analyze exploded" });
      return json(200, analyzeBodyFor(i));
    }
    const om = /^\/api\/outputs\/(o-\d+)\/panels$/.exec(path);
    if (om) {
      const n = Number(om[1]!.slice(2));
      const i = Math.floor(n / 10);
      const j = n % 10;
      return json(200, placed(i, j) ? [{ dashboardId: DASHBOARD_ID, panelId: `x-${i}` }] : []);
    }
    if (path === `/api/dashboards/${DASHBOARD_ID}/export`) {
      return json(200, {
        version: 1,
        dashboard: { name: "Main", appearance: {}, layout: dashboardItems[0]!.layout },
        panels: snapshotPanels,
      });
    }
    return json(404, { message: `unexpected ${path}` });
  };

  const warnings: string[] = [];
  const http = new HelioHttpClient({ baseUrl: "https://helio.test", pat: "x" } as HelioConfig, {
    fetchImpl,
    sleep: () => Promise.resolve(),
    warn: (m: string) => warnings.push(m),
  });
  return {
    api: new HelioApi(http),
    fetchImpl,
    warnings,
    stats: () => ({ total, peakInFlight: peak, byRoute: { ...byRoute }, paths: [...paths] }),
  };
}

/** Everything but the wall-clock stamp. */
export function stripGeneratedAt<T extends { generatedAt?: string }>(
  ctx: T,
): Omit<T, "generatedAt"> {
  const { generatedAt: _ignored, ...rest } = ctx;
  return rest;
}
