import { expect, type Page } from "@playwright/test";

import { isBackgroundRead } from "./backgroundReads";

const CSRF = { "X-Helio-Requested-With": "1" };
export const AUTH = { prefix: "hel1632", displayName: "HEL-1632", domain: "example.test" } as const;
export const SAMPLE_URL = /\/api\/data-sources\/[^/]+\/sample(\?.*)?$/;

interface Seeded {
  pipelineId: string;
  chartId: string;
  metricId: string;
  stepIds: string[];
}

async function post<T>(page: Page, url: string, data: unknown): Promise<T> {
  const res = await page.request.post(url, { data, headers: CSRF });
  expect(res.status(), `${url} ${await res.text()}`).toBeLessThan(300);
  return (await res.json()) as T;
}

interface SeedOptions {
  /** Add a server-only step (convertformat) after compute, with an Output on it. */
  serverStep?: boolean;
  /** Add an AI step after compute, with an Output on it (never run: no model key is needed to save it). */
  aiStep?: boolean;
}

/** 14 rows, durations 260..351; filter >= 260 keeps all 14. Chart Output on the filter, metric Output on the compute step. */
export async function seed(
  page: Page,
  options: SeedOptions = {},
): Promise<Seeded & { extraOutputId?: string }> {
  const rows = Array.from({ length: 14 }, (_, i) => [
    `2026-09-${String(i + 10).padStart(2, "0")}`,
    i % 5 === 0 ? "failed" : "success",
    260 + i * 7,
    `note ${i}`,
  ]);
  const source = await post<{ id: string }>(page, "/api/data-sources", {
    name: "hel1632-src-runs",
    type: "static",
    columns: [
      { name: "date", type: "string" },
      { name: "status", type: "string" },
      { name: "duration_s", type: "integer" },
      { name: "note", type: "string" },
    ],
    rows,
  });
  const pipeline = await post<{ id: string }>(page, "/api/pipelines", {
    name: "hel1632-pipe-runs",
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
  const stepIds = [filter.id, sort.id, compute.id];
  const output = (kind: string, name: string, nodeStepId: string, config: unknown) =>
    post<{ id: string }>(page, `/api/pipelines/${pipeline.id}/outputs`, {
      kind,
      name,
      nodeStepId,
      config,
    });
  const chart = await output("chart", "Run duration", filter.id, {
    chartType: "line",
    fieldMapping: { xAxis: "date", yAxis: "duration_s" },
  });
  const metric = await output("metric", "Avg minutes", compute.id, {
    fieldMapping: {},
    aggregation: { value: "duration_min", agg: "avg" },
    label: "Avg minutes",
  });
  let extraOutputId: string | undefined;
  if (options.serverStep) {
    const convert = await step("convertformat", { field: "note", from: "text", to: "markdown" });
    stepIds.push(convert.id);
    extraOutputId = (await output("table", "Converted", convert.id, {})).id;
  }
  if (options.aiStep) {
    const ai = await step("generatetext", {
      inputField: "note",
      instruction: "Summarise this note",
      outputField: "summary",
    });
    stepIds.push(ai.id);
    extraOutputId = (await output("table", "AI summary", ai.id, {})).id;
  }
  if (!options.aiStep) await post(page, `/api/pipelines/${pipeline.id}/run`, {});
  return {
    pipelineId: pipeline.id,
    chartId: chart.id,
    metricId: metric.id,
    stepIds,
    extraOutputId,
  };
}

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

export async function openPipeline(page: Page, pipelineId: string): Promise<void> {
  const sample = page.waitForResponse((r) =>
    SAMPLE_URL.test(new URL(r.url()).pathname + new URL(r.url()).search),
  );
  await page.goto(`/pipelines/${pipelineId}`);
  await sample;
  await expect(page.getByRole("region", { name: /^Rows after step 1/ })).toBeVisible();
  await expect(page.locator(".step-preview__body tbody tr").first()).toBeVisible();
  await page.waitForLoadState("networkidle");
}

export const column = (page: Page) => page.getByRole("region", { name: "Live Output" });
/** Sets the filter value like a keystroke; resolves with ms until step 1's count text changed AND ms until the live column's
 *  rows-out tile changed (-1 when it never did within 2 s). */
export async function timedFilterEdit(
  page: Page,
  value: string,
): Promise<{ count: number; live: number }> {
  return page.evaluate(
    (next) =>
      new Promise<{ count: number; live: number }>((resolve) => {
        const inputs = document.querySelectorAll<HTMLInputElement>(
          ".pipeline-detail-page__filter-condition-row input",
        );
        const target = document.querySelector(".spine-row .spine-row__count");
        const field = inputs[inputs.length - 1];
        if (!field || !target) return resolve({ count: -1, live: -1 });
        const rowsTile = () =>
          [...document.querySelectorAll(".live-output__tile")]
            .find((t) => t.textContent?.includes("Rows out"))
            ?.querySelector(".live-output__tile-value");
        const beforeCount = target.textContent;
        const beforeRows = rowsTile()?.textContent ?? null;
        const out = { count: -2, live: -1 };
        const start = performance.now();
        const check = () => {
          if (out.count < 0 && target.textContent !== beforeCount)
            out.count = performance.now() - start;
          const now = rowsTile()?.textContent ?? null;
          if (out.live < 0 && now !== null && now !== beforeRows)
            out.live = performance.now() - start;
          if (out.count >= 0 && out.live >= 0) {
            observer.disconnect();
            resolve(out);
          }
        };
        const observer = new MutationObserver(check);
        observer.observe(document.body, { childList: true, characterData: true, subtree: true });
        const setter = Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, "value")!.set!;
        setter.call(field, next);
        field.dispatchEvent(new Event("input", { bubbles: true }));
        setTimeout(() => {
          observer.disconnect();
          resolve(out);
        }, 2000);
      }),
    value,
  );
}
