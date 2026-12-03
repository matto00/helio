import { expect, type Page } from "@playwright/test";

export const CSRF = { "X-Helio-Requested-With": "1" };
export const AUTH = { prefix: "hel1579", displayName: "HEL-1579", domain: "example.test" } as const;

interface Seeded {
  pipelineId: string;
  stepIds: string[];
}

export async function seedPipeline(
  page: Page,
  withBranch = false,
  manyKinds = false,
): Promise<Seeded> {
  const post = async <T>(url: string, data: unknown): Promise<T> => {
    const res = await page.request.post(url, { data, headers: CSRF });
    expect(res.status(), `${url} ${await res.text()}`).toBeLessThan(300);
    return (await res.json()) as T;
  };
  const rows = Array.from({ length: 14 }, (_, i) => [
    `2026-09-${String(i + 10).padStart(2, "0")}`,
    i % 5 === 0 ? "failed" : "success",
    260 + i * 7,
  ]);
  const source = await post<{ id: string }>("/api/data-sources", {
    name: "newshist-src-runs",
    type: "static",
    columns: [
      { name: "date", type: "string" },
      { name: "status", type: "string" },
      { name: "duration_s", type: "integer" },
    ],
    rows,
  });
  const pipeline = await post<{ id: string }>("/api/pipelines", {
    name: "newshist-pipe-runs-trend",
    roots: [{ sourceId: source.id }],
  });
  const step = (type: string, config: unknown, extra: object = {}) =>
    post<{ id: string }>(`/api/pipelines/${pipeline.id}/steps`, { type, config, ...extra });
  const filter = await step("filter", {
    combinator: "and",
    conditions: [{ field: "duration_s", operator: ">=", value: "260" }],
  });
  const sort = await step("sort", { sortBy: [{ field: "date", direction: "asc" }] });
  const compute = await step("compute", {
    column: "duration_min",
    expression: "duration_s / 60",
    type: "float",
  });
  const stepIds = [filter.id, sort.id, compute.id];
  if (manyKinds) {
    // One step per op kind that has a hand-written editor, so the audit walks every editor's markup.
    const kinds: [string, unknown][] = [
      ["cast", { casts: { duration_s: "float" } }],
      ["rename", { renames: { status: "state" } }],
      ["datebucket", { field: "date", granularity: "month", outputColumn: "month" }],
      ["dedupe", { keys: ["date"], keep: "first" }],
      ["fillnull", { columns: ["duration_min"], strategy: "constant", value: "0" }],
      ["stringops", { operation: "upper", field: "state", outputColumn: "state_up" }],
      [
        "window",
        {
          partitionBy: [],
          orderBy: [{ field: "date", direction: "asc" }],
          function: "row_number",
          outputColumn: "rn",
        },
      ],
      ["select", { fields: ["date", "state", "duration_s", "duration_min", "rn"] }],
      ["limit", { count: 20 }],
      ["assert", { rules: [{ kind: "notNull", field: "date", params: {}, severity: "warn" }] }],
      [
        "aggregate",
        {
          groupBy: [{ name: "state", type: "string" }],
          aggregations: [{ alias: "n", fn: "count", field: "date" }],
        },
      ],
      ["pivot", { index: ["state"], column: "state", values: "n", agg: "sum" }],
      ["unpivot", { idVars: ["state"], valueVars: ["n"], varName: "k", valueName: "v" }],
      ["splittext", { field: "state", mode: "paragraph", headingLevel: 1, indexField: "i" }],
    ];
    for (const [type, config] of kinds) {
      try {
        const res = await page.request.post(`/api/pipelines/${pipeline.id}/steps`, {
          data: { type, config },
          headers: CSRF,
        });
        if (res.status() < 300) stepIds.push(((await res.json()) as { id: string }).id);
        else console.log(`[HEL-1579 e2e] seed skipped ${type}: ${res.status()}`);
      } catch (err) {
        console.log(`[HEL-1579 e2e] seed skipped ${type}: ${String(err)}`);
      }
    }
  }
  if (withBranch) {
    const branch = await step("limit", { count: 3 }, { parentStepId: sort.id, attachAsTail: true });
    stepIds.push(branch.id);
  }
  await post(`/api/pipelines/${pipeline.id}/outputs`, {
    kind: "table",
    name: "runs_trend",
    config: {},
    nodeStepId: compute.id,
  });
  await post(`/api/pipelines/${pipeline.id}/run`, {});
  return { pipelineId: pipeline.id, stepIds };
}
