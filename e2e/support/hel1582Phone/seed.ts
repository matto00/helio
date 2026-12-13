// Shared fixtures and probes for the HEL-1582 phone pipeline e2e specs (`hel1582-mobile-pipeline-*.spec.ts` and the
// per-viewport sweep specs `hel1582-sweep-<width>.spec.ts`): the seed (`seedPipeline`), the AC1 fit assertion and the
// two-axis touch-floor sweep (`sweepFloor`). Split out so the heavy sweeps can land on different CI shards.
import { expect, type Page } from "@playwright/test";

import { gotoAndAwaitAppBoot } from "../appBootWait";

export const CSRF = { "X-Helio-Requested-With": "1" };
export const AUTH = { prefix: "hel1582", displayName: "HEL-1582", domain: "example.test" } as const;
export const THEMES = ["dark", "light"] as const;
export const SIZES = [
  { width: 375, height: 812 },
  { width: 390, height: 844 },
  { width: 768, height: 1024 },
] as const;

/** `wide` adds columns so the step preview's "N fields" disclosure renders (it replaces the chip row above 12 fields);
 *  `maximal` is the deliberately widest fixture: long names, an 8-field AI step, a branch lane and several Outputs. */
export async function seedPipeline(
  page: Page,
  manyKinds = false,
  run = true,
  wide = false,
  maximal = false,
): Promise<string> {
  wide = wide || manyKinds || maximal;
  const longTag = maximal
    ? "-with-a-deliberately-very-long-name-that-cannot-fit-on-one-line-at-375"
    : "";
  const extraColumns = wide
    ? Array.from(
        { length: 14 },
        (_, i) =>
          `extra_column_${String(i + 1).padStart(2, "0")}${longTag.slice(0, maximal ? 40 : 0)}`,
      )
    : [];
  const post = async <T>(url: string, data: unknown): Promise<T> => {
    const res = await page.request.post(url, { data, headers: CSRF });
    expect(res.status(), `${url} ${await res.text()}`).toBeLessThan(300);
    return (await res.json()) as T;
  };
  const rows = Array.from({ length: 14 }, (_, i) => [
    `2026-09-${String(i + 10).padStart(2, "0")}`,
    i % 5 === 0 ? "failed" : "success",
    260 + i * 7,
    ...extraColumns.map((_c, j) => `v${i}-${j}`),
  ]);
  const source = await post<{ id: string }>("/api/data-sources", {
    name: `hel1582-src-runs${longTag}`,
    type: "static",
    columns: [
      { name: "date", type: "string" },
      { name: "status", type: "string" },
      { name: "duration_s", type: "integer" },
      ...extraColumns.map((name) => ({ name, type: "string" })),
    ],
    rows,
  });
  const pipeline = await post<{ id: string }>("/api/pipelines", {
    name: `hel1582-pipe-runs-trend${longTag}`,
    roots: [{ sourceId: source.id }],
  });
  const step = (type: string, config: unknown) =>
    post<{ id: string }>(`/api/pipelines/${pipeline.id}/steps`, { type, config });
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
  if (manyKinds) {
    // One step per op kind that has a hand-written editor, so the sheet sweep walks every editor's markup.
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
    // A second source for the union step's "Other source" picker.
    const other = await post<{ id: string }>("/api/data-sources", {
      name: "hel1582-src-other",
      type: "static",
      columns: [
        { name: "date", type: "string" },
        { name: "status", type: "string" },
        { name: "duration_s", type: "integer" },
      ],
      rows: [["2026-09-01", "ok", 1]],
    });
    kinds.push([
      "union",
      { secondaryInput: { kind: "source", dataSourceId: other.id }, mode: "byPosition" },
    ]);
    // The remaining OP_TYPES kinds, so the sheet sweeps cover every editor the server accepts. `analyzewithai` has four
    // output fields so its middle rows have both move buttons enabled.
    const sec = { kind: "source", dataSourceId: other.id };
    kinds.push(
      ["join", { secondaryInput: sec, joinKey: "date", joinType: "inner" }],
      [
        "lookup",
        { secondaryInput: sec, sourceKey: "date", lookupKey: "date", columns: ["status"] },
      ],
      ["upsertsource", { target: { kind: "newSource", name: "hel1582-upsert" }, mode: "append" }],
      ["extractheadings", { field: "state", indexField: "hi", levelField: "hl" }],
      [
        "chunkbytokencount",
        {
          field: "state",
          targetTokenCount: 100,
          encoding: "o200k_base",
          indexField: "ci",
          tokenCountField: "ct",
        },
      ],
      ["convertformat", { field: "state", from: "csv", to: "json", outputField: "cf" }],
      [
        "analyzewithai",
        {
          inputField: "state",
          instruction: "Summarise",
          outputSchema: (maximal
            ? ["a", "b", "c", "d", "e", "f", "g", "h"]
            : ["a", "b", "c", "d"]
          ).map((name) => ({
            name: maximal ? `${name}_a_long_output_field_name_for_wrapping` : name,
            type: "string",
          })),
        },
      ],
      ["generatetext", { inputField: "state", instruction: "Write", outputField: "gt" }],
    );
    const rejected: string[] = [];
    for (const [type, config] of kinds) {
      const res = await page.request.post(`/api/pipelines/${pipeline.id}/steps`, {
        data: { type, config },
        headers: CSRF,
      });
      if (res.status() >= 300)
        rejected.push(`${type}:${res.status()} ${(await res.text()).slice(0, 160)}`);
    }
    // Fail loudly: a kind the server rejects would silently drop out of the every-editor sweeps.
    expect(rejected, "step kinds the server refused to seed").toEqual([]);
  }
  if (maximal) {
    // A branch lane off the compute step, and several Outputs with long names.
    await post(`/api/pipelines/${pipeline.id}/steps`, {
      type: "limit",
      config: { count: 5 },
      parentStepId: compute.id,
      attachAsTail: true,
    });
    for (const [i, nodeStepId] of [filter.id, sort.id].entries()) {
      await post(`/api/pipelines/${pipeline.id}/outputs`, {
        kind: "table",
        name: `extra_output_${i + 1}${longTag}`,
        config: {},
        nodeStepId,
      });
    }
  }
  await post(`/api/pipelines/${pipeline.id}/outputs`, {
    kind: "table",
    name: `runs_trend${longTag}`,
    config: {},
    nodeStepId: compute.id,
  });
  // A never-run pipeline (every newly created one) has no status label: the schedule chip starts the status line.
  if (run) await post(`/api/pipelines/${pipeline.id}/run`, {});
  return pipeline.id;
}

export async function openPipeline(
  page: Page,
  pipelineId: string,
  theme: "dark" | "light" = "dark",
) {
  await page.evaluate((t) => window.localStorage.setItem("helio-theme", t), theme);
  // HEL-2112: wait on the app's own boot signal (HEL-2111) instead of spending the 5 s expect window on a cold boot.
  await gotoAndAwaitAppBoot(page, `/pipelines/${pipelineId}`);
  await expect(page.locator(".spine-row").first()).toBeVisible();
  await expect(page.locator("html")).toHaveAttribute("data-theme", theme);
  await page.evaluate(() => document.fonts.ready);
}
