import { expect, type Locator, type Page } from "@playwright/test";

// HEL-2033: seed + geometry helpers shared by the resizable-pane specs.

const CSRF = { "X-Helio-Requested-With": "1" };
export const AUTH = { prefix: "hel2033", displayName: "HEL-2033", domain: "example.test" } as const;
export const SAMPLE_URL = /\/api\/data-sources\/[^/]+\/sample(\?.*)?$/;
export const SPINE = "Resize steps list";
export const EDITOR = "Resize step editor and preview";
export const OUTPUT = "Resize output pane";
const SORT_STEP_COUNT = 30;
const TALL_CONDITIONS = 14;

async function post<T>(page: Page, url: string, data: unknown): Promise<T> {
  const res = await page.request.post(url, { data, headers: CSRF });
  expect(res.status(), `${url} ${await res.text()}`).toBeLessThan(300);
  return (await res.json()) as T;
}

/** A pipeline with one tall filter step (14 conditions), 30 sort steps after it (a long step list), a chart Output on the
 *  filter step and a table Output on the first sort step; run once. Every row is created by this user and removed with it. */
export async function seed(page: Page): Promise<{ pipelineId: string }> {
  const rows = Array.from({ length: 14 }, (_, i) => [
    `2026-09-${String(i + 10).padStart(2, "0")}`,
    i % 5 === 0 ? "failed" : "success",
    260 + i * 7,
  ]);
  const source = await post<{ id: string }>(page, "/api/data-sources", {
    name: "hel2033-src-runs",
    type: "static",
    columns: [
      { name: "date", type: "string" },
      { name: "status", type: "string" },
      { name: "duration_s", type: "integer" },
    ],
    rows,
  });
  const pipeline = await post<{ id: string }>(page, "/api/pipelines", {
    name: "hel2033-pipe-runs",
    roots: [{ sourceId: source.id }],
  });
  const step = (type: string, config: unknown) =>
    post<{ id: string }>(page, `/api/pipelines/${pipeline.id}/steps`, { type, config });
  const filter = await step("filter", {
    combinator: "and",
    conditions: Array.from({ length: TALL_CONDITIONS }, () => ({
      field: "duration_s",
      operator: ">=",
      value: "0",
    })),
  });
  const firstSort = await step("sort", { sortBy: [{ field: "date", direction: "asc" }] });
  for (let i = 1; i < SORT_STEP_COUNT; i += 1) {
    await step("sort", { sortBy: [{ field: "date", direction: i % 2 === 0 ? "asc" : "desc" }] });
  }
  await post(page, `/api/pipelines/${pipeline.id}/outputs`, {
    kind: "chart",
    name: "Run duration",
    nodeStepId: filter.id,
    config: { chartType: "line", fieldMapping: { xAxis: "date", yAxis: "duration_s" } },
  });
  await post(page, `/api/pipelines/${pipeline.id}/outputs`, {
    kind: "table",
    name: "Run table",
    nodeStepId: firstSort.id,
    config: {},
  });
  await post(page, `/api/pipelines/${pipeline.id}/run`, {});
  return { pipelineId: pipeline.id };
}

/** Sizes the window, opens the pipeline and waits for the spine body, the first sample and a settled network. */
export async function openPipeline(
  page: Page,
  pipelineId: string,
  size: { width: number; height: number },
  theme: "light" | "dark" = "dark",
): Promise<void> {
  await page.setViewportSize(size);
  await page.evaluate((t) => window.localStorage.setItem("helio-theme", t), theme);
  const sample = page.waitForResponse((r) => SAMPLE_URL.test(new URL(r.url()).pathname));
  await page.goto(`/pipelines/${pipelineId}`);
  await sample;
  await page.waitForLoadState("networkidle");
  await expect(page.locator(".spine-body")).toBeVisible();
}

export function separator(page: Page, name: string): Locator {
  return page.getByRole("separator", { name });
}

export async function width(locator: Locator): Promise<number> {
  return (await locator.evaluate((el) => el.getBoundingClientRect().width)) as number;
}

export async function height(locator: Locator): Promise<number> {
  return (await locator.evaluate((el) => el.getBoundingClientRect().height)) as number;
}

/** Presses on the handle's centre, moves by (dx, dy) in steps and, by default, releases. */
export async function dragBy(
  page: Page,
  handle: Locator,
  dx: number,
  dy: number,
  release = true,
): Promise<void> {
  const box = await handle.boundingBox();
  if (box === null) throw new Error("handle has no box");
  const x = box.x + box.width / 2;
  const y = box.y + box.height / 2;
  await page.mouse.move(x, y);
  await page.mouse.down();
  await page.mouse.move(x + dx, y + dy, { steps: 12 });
  if (release) await page.mouse.up();
}

export async function ariaNow(handle: Locator): Promise<number> {
  return Number(await handle.getAttribute("aria-valuenow"));
}

/** The stored sizes for the signed-in user (the only `helio.pipelinePaneSizes.*` key), or null. */
export async function storedSizes(page: Page): Promise<Record<string, number> | null> {
  return page.evaluate(() => {
    const key = Object.keys(window.localStorage).find((k) =>
      k.startsWith("helio.pipelinePaneSizes."),
    );
    return key === undefined ? null : JSON.parse(window.localStorage.getItem(key) ?? "null");
  });
}
