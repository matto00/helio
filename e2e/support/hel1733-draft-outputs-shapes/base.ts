import { expect, type Page } from "@playwright/test";

import { isBackgroundRead } from "../backgroundReads";

// Shared by the parts of the HEL-1733 spec (split by HEL-1778); moved verbatim from the original spec file.
export const CSRF = { "X-Helio-Requested-With": "1" };
export const AUTH = { prefix: "hel1733", displayName: "HEL-1733", domain: "example.test" } as const;
export const DRAFT_TEXT = "Draft · unsaved changes";

export type Viewport = "desktop" | "phone";
export type Theme = "light" | "dark";

export const SAVED_OUTPUT = "hel1733 saved chart";

export async function post<T>(page: Page, url: string, data: unknown): Promise<T> {
  const res = await page.request.post(url, { data, headers: CSRF });
  expect(res.status(), `${url} ${await res.text()}`).toBeLessThan(300);
  return (await res.json()) as T;
}

export interface Seeded {
  pipelineId: string;
  stepIds: string[];
  outputId: string;
  dashboardId: string;
}

/** 14 rows; steps filter, sort, compute; a chart Output on sort bound to a panel on a dashboard. */
export async function seed(page: Page): Promise<Seeded> {
  const rows = Array.from({ length: 14 }, (_, i) => [
    `2026-09-${String(i + 10).padStart(2, "0")}`,
    i % 5 === 0 ? "failed" : "success",
    260 + i * 7,
  ]);
  const source = await post<{ id: string }>(page, "/api/data-sources", {
    name: "hel1733-src-runs",
    type: "static",
    columns: [
      { name: "date", type: "string" },
      { name: "status", type: "string" },
      { name: "duration_s", type: "integer" },
    ],
    rows,
  });
  const pipeline = await post<{ id: string }>(page, "/api/pipelines", {
    name: "hel1733-pipe-runs",
    roots: [{ sourceId: source.id }],
  });
  const step = (type: string, config: unknown) =>
    post<{ id: string }>(page, `/api/pipelines/${pipeline.id}/steps`, { type, config });
  const filter = await step("filter", {
    combinator: "and",
    conditions: [{ field: "duration_s", operator: ">=", value: "260" }],
  });
  const sort = await step("sort", { sortBy: [{ field: "date", direction: "asc" }] });
  const compute = await step("compute", {
    column: "duration_min",
    expression: "$duration_s / 60",
    type: "float",
  });
  const output = await post<{ id: string }>(page, `/api/pipelines/${pipeline.id}/outputs`, {
    kind: "chart",
    name: SAVED_OUTPUT,
    nodeStepId: sort.id,
    config: { chartType: "line", fieldMapping: SEEDED_MAPPING },
  });
  await post(page, `/api/pipelines/${pipeline.id}/run`, {});
  const dashboard = await post<{ id: string }>(page, "/api/dashboards", {
    name: "hel1733-dash",
  });
  await post(page, "/api/panels", {
    dashboardId: dashboard.id,
    title: "hel1733 panel",
    type: "output",
    config: { outputId: output.id },
  });
  return {
    pipelineId: pipeline.id,
    stepIds: [filter.id, sort.id, compute.id],
    outputId: output.id,
    dashboardId: dashboard.id,
  };
}

/** Everything the page asks of /api (any method) from now until `stop` is called. */
export function recordApi(page: Page): { stop: () => string[] } {
  const log: string[] = [];
  const onRequest = (r: { method(): string; url(): string }) => {
    const { pathname, search } = new URL(r.url());
    if (pathname.startsWith("/api/") && !isBackgroundRead(r.method(), r.url()))
      log.push(`${r.method()} ${pathname}${search}`);
  };
  page.on("request", onRequest);
  return {
    stop: () => {
      page.off("request", onRequest);
      return log;
    },
  };
}

/** An Output or step write, or ANY request that names a client id (`draft-...`) other than the save and the preview. */
export function forbidden(log: string[]): string[] {
  return log.filter(
    (r) =>
      (!r.startsWith("GET ") &&
        /\/(outputs|pipeline-steps|steps)(\/|$|\?)/.test(r.replace(/\/draft\/save/, ""))) ||
      /draft-[0-9a-z]/.test(r.replace(/\/draft\/save|\/draft-preview/g, "")),
  );
}

export const SEEDED_MAPPING = { xAxis: "date", yAxis: "duration_s" };
export interface StoredOutput {
  id: string;
  name: string;
  config: Record<string, unknown>;
}

export const NEW = "hel1733 new output";
