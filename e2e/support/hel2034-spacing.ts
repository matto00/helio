import { expect, type Locator, type Page } from "@playwright/test";

import { evidencePath } from "./evidencePath";

// HEL-2034: shared seeding and in-page measurement helpers for the spacing specs. jsdom has no layout, so every
// number comes from getBoundingClientRect / getComputedStyle in the real app. Each measurement is logged as `M|...`
// so a committed run output doubles as the measurement record.

export const CSRF = { "X-Helio-Requested-With": "1" };
export const AUTH = { prefix: "hel2034", displayName: "HEL-2034", domain: "example.test" } as const;
export const THEMES = ["light", "dark"] as const;
export type Theme = (typeof THEMES)[number];
export const TOLERANCE = 1;

export async function setTheme(page: Page, theme: Theme): Promise<void> {
  await page.evaluate((t) => window.localStorage.setItem("helio-theme", t), theme);
}

/** Soft: every state is measured and logged even when an earlier one is red. */
export function near(actual: number, expected: number, what: string): void {
  expect
    .soft(Math.abs(actual - expected), `${what}: expected ${expected}, measured ${actual}`)
    .toBeLessThanOrEqual(TOLERANCE);
}

export function atLeast(actual: number, min: number, what: string): void {
  expect
    .soft(actual, `${what}: expected >= ${min}, measured ${actual}`)
    .toBeGreaterThanOrEqual(min);
}

/**
 * Evidence screenshot, `<HEL2034_SHOT>-<name>.png` under the gitignored e2e-evidence/HEL-2034. Opt-in: a no-op unless
 * HEL2034_SHOT is set (CI never sets it), so the measurements run without paying for full-page screenshots.
 */
export async function shot(page: Page, name: string): Promise<void> {
  const prefix = process.env.HEL2034_SHOT;
  if (!prefix) return;
  await page.screenshot({ path: evidencePath("HEL-2034", `${prefix}-${name}.png`) });
}

export function log(label: string, value: unknown): void {
  console.log(`M|${label}|${typeof value === "string" ? value : JSON.stringify(value)}`);
}

export async function post<T>(page: Page, url: string, data: unknown): Promise<T> {
  const res = await page.request.post(url, { data, headers: CSRF });
  expect(res.status(), `${url} ${await res.text()}`).toBeLessThan(300);
  return (await res.json()) as T;
}

export interface SeededPipeline {
  pipelineId: string;
  /** The step ids of the depth-1 branch lane (B1 then B2) and of the depth-2 branch lane (B3). */
  depth1StepId: string;
  depth2StepId: string;
  outputId: string;
  sourceId: string;
}

/** A trunk of three steps, a branch lane under step 2 (depth 1) holding two steps, and a branch under the first of
 *  those (depth 2). The Output is bound to the last trunk step and the pipeline is run once. */
export async function seedBranchPipeline(page: Page): Promise<SeededPipeline> {
  const source = await post<{ id: string }>(page, "/api/data-sources", {
    name: "hel2034-src",
    type: "static",
    columns: [
      { name: "date", type: "string" },
      { name: "status", type: "string" },
      { name: "duration_s", type: "integer" },
    ],
    rows: Array.from({ length: 6 }, (_, i) => [`2026-09-1${i}`, "ok", 260 + i]),
  });
  const pipeline = await post<{ id: string }>(page, "/api/pipelines", {
    name: "hel2034-pipe",
    roots: [{ sourceId: source.id }],
  });
  const step = (type: string, config: unknown, extra: object = {}) =>
    post<{ id: string }>(page, `/api/pipelines/${pipeline.id}/steps`, { type, config, ...extra });
  await step("filter", {
    combinator: "and",
    conditions: [{ field: "duration_s", operator: ">=", value: "260" }],
  });
  const sort = await step("sort", { sortBy: [{ field: "date", direction: "asc" }] });
  const compute = await step("compute", {
    column: "duration_min",
    expression: "duration_s / 60",
    type: "float",
  });
  const b1 = await step("limit", { count: 5 }, { parentStepId: sort.id, attachAsTail: true });
  await step("limit", { count: 4 }, { parentStepId: b1.id });
  const b3 = await step("limit", { count: 3 }, { parentStepId: b1.id, attachAsTail: true });
  const output = await post<{ id: string }>(page, `/api/pipelines/${pipeline.id}/outputs`, {
    kind: "table",
    name: "hel2034_out",
    config: {},
    nodeStepId: compute.id,
  });
  await post(page, `/api/pipelines/${pipeline.id}/run`, {});
  return {
    pipelineId: pipeline.id,
    depth1StepId: b1.id,
    depth2StepId: b3.id,
    outputId: output.id,
    sourceId: source.id,
  };
}

/** A dashboard with one Output panel bound to `outputId`; returns its id. */
export async function seedOutputDashboard(page: Page, outputId: string): Promise<string> {
  const dashboard = await post<{ id: string }>(page, "/api/dashboards", { name: "hel2034 board" });
  await post(page, "/api/panels", {
    dashboardId: dashboard.id,
    title: "hel2034 panel",
    type: "output",
    config: { outputId },
  });
  return dashboard.id;
}

/** A dataset source with three declared fields and `rowCount` rows (more than one page when over the page size). */
export async function seedDatasetSource(page: Page, rowCount = 60): Promise<string> {
  const source = await post<{ id: string }>(page, "/api/data-sources", {
    name: "hel2034-dataset",
    type: "static",
    columns: [
      { name: "name", type: "string", required: false },
      { name: "qty", type: "integer", required: false },
      { name: "note", type: "string", required: false },
    ],
    rows: Array.from({ length: rowCount }, (_, i) => [`item ${i}`, i, `n${i}`]),
  });
  return source.id;
}

export interface Box {
  left: number;
  right: number;
  top: number;
  bottom: number;
  width: number;
  height: number;
}

export async function box(locator: Locator): Promise<Box> {
  return locator.evaluate((el) => {
    const r = el.getBoundingClientRect();
    return {
      left: r.left,
      right: r.right,
      top: r.top,
      bottom: r.bottom,
      width: r.width,
      height: r.height,
    };
  });
}

export interface LaneClearance {
  /** Branch depth of the lane (1 = a branch of the trunk). */
  depth: number;
  /** Right edges of every ancestor lane's drawn line (the `::before` of each ancestor `.spine-lane__steps`). */
  ancestorLineRights: number[];
  labelLeft: number;
  /** The lane's own first-row left edge. */
  rowLeft: number;
  /** Bottom edge of the label minus the top edge of the first row. */
  labelToRow: number;
  /** The selected row's left edge when the selected row is in this lane, else NaN. */
  selectedLeft: number;
}

/** Every branch lane's label, first row and selected row, against the lines of all ancestor lanes. */
export async function measureLaneClearance(page: Page): Promise<LaneClearance[]> {
  return page.evaluate(() => {
    const out: LaneClearance[] = [];
    for (const lane of Array.from(document.querySelectorAll<HTMLElement>(".spine-lane--sub"))) {
      const ancestorLineRights: number[] = [];
      let cursor: HTMLElement | null = lane.parentElement;
      let depth = 1;
      while (cursor) {
        if (cursor.matches("ol.spine-lane__steps")) {
          const line = getComputedStyle(cursor, "::before");
          const left = cursor.getBoundingClientRect().left + parseFloat(line.left);
          ancestorLineRights.push(left + parseFloat(line.width));
        }
        if (cursor.matches(".spine-lane--sub")) depth += 1;
        cursor = cursor.parentElement;
      }
      const label = lane.querySelector<HTMLElement>(":scope > .spine-lane__label");
      const firstRow = lane.querySelector<HTMLElement>(":scope > ol > li > .spine-row");
      const selected = lane.querySelector<HTMLElement>(":scope > ol > li > .spine-row--selected");
      if (!label || !firstRow) continue;
      const l = label.getBoundingClientRect();
      const r = firstRow.getBoundingClientRect();
      out.push({
        depth,
        ancestorLineRights,
        labelLeft: l.left,
        rowLeft: r.left,
        labelToRow: r.top - l.bottom,
        selectedLeft: selected ? selected.getBoundingClientRect().left : Number.NaN,
      });
    }
    return out;
  });
}

export interface ControlBox {
  name: string;
  width: number;
  height: number;
  radius: string;
  borderWidths: string;
  borderColors: string;
}

/** The computed box of one control: size, radius, border widths and colours (top/right/bottom/left). */
export async function controlBox(locator: Locator, name: string): Promise<ControlBox> {
  return locator.evaluate((el, n) => {
    const r = el.getBoundingClientRect();
    const cs = getComputedStyle(el);
    return {
      name: n,
      width: r.width,
      height: r.height,
      radius: cs.borderTopLeftRadius,
      borderWidths: [
        cs.borderTopWidth,
        cs.borderRightWidth,
        cs.borderBottomWidth,
        cs.borderLeftWidth,
      ].join(" "),
      borderColors: [
        cs.borderTopColor,
        cs.borderRightColor,
        cs.borderBottomColor,
        cs.borderLeftColor,
      ].join(" "),
    };
  }, name);
}

/** Vertical gap from the bottom of `a` to the top of `b` (both resolved by CSS selector, first match). */
export async function verticalGap(page: Page, a: string, b: string): Promise<number> {
  return page.evaluate(
    ([sa, sb]) => {
      const ea = document.querySelector(sa);
      const eb = document.querySelector(sb);
      if (!ea || !eb) return Number.NaN;
      return eb.getBoundingClientRect().top - ea.getBoundingClientRect().bottom;
    },
    [a, b],
  );
}
