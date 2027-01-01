import { expect, type Page } from "@playwright/test";

import { isBackgroundRead } from "./backgroundReads";

export const CSRF = { "X-Helio-Requested-With": "1" };
export const AUTH = { prefix: "hel1631", displayName: "HEL-1631", domain: "example.test" } as const;
const SAMPLE_URL = /\/api\/data-sources\/[^/]+\/sample(\?.*)?$/;

interface Seeded {
  pipelineId: string;
  stepIds: string[];
  email: string;
}

async function post<T>(page: Page, url: string, data: unknown): Promise<T> {
  const res = await page.request.post(url, { data, headers: CSRF });
  expect(res.status(), `${url} ${await res.text()}`).toBeLessThan(300);
  return (await res.json()) as T;
}

interface SeedOptions {
  /** Include a server-only step (convertformat) after the client steps. */
  serverStep?: boolean;
  /** Seed the second step disabled. */
  disableSort?: boolean;
}

/** 14 rows, durations 260..351; filter >= 260 keeps all 14, so each +7 of the threshold removes one more row. */
export async function seed(page: Page, email: string, options: SeedOptions = {}): Promise<Seeded> {
  const rows = Array.from({ length: 14 }, (_, i) => [
    `2026-09-${String(i + 10).padStart(2, "0")}`,
    i % 5 === 0 ? "failed" : "success",
    260 + i * 7,
    `note ${i}`,
  ]);
  const source = await post<{ id: string }>(page, "/api/data-sources", {
    name: "hel1631-src-runs",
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
    name: "hel1631-pipe-runs",
    roots: [{ sourceId: source.id }],
  });
  const step = (type: string, config: unknown, extra: object = {}) =>
    post<{ id: string }>(page, `/api/pipelines/${pipeline.id}/steps`, { type, config, ...extra });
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
  if (options.serverStep) {
    const convert = await step("convertformat", { field: "note", from: "text", to: "markdown" });
    stepIds.push(convert.id);
  }
  if (options.disableSort) {
    const res = await page.request.patch(`/api/pipeline-steps/${sort.id}`, {
      data: { enabled: false },
      headers: CSRF,
    });
    expect(res.status(), await res.text()).toBeLessThan(300);
  }
  await post(page, `/api/pipelines/${pipeline.id}/run`, {});
  return { pipelineId: pipeline.id, stepIds, email };
}

/** Everything the page asks of /api, any method, from now until the returned reader is called. */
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

/** Opens the pipeline and waits until the page has settled: spine rows, the one preview request and the source sample. */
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

export const filterValueInput = (page: Page) =>
  page.locator(".pipeline-detail-page__filter-condition-row input").last();
export const stepCount = (page: Page, n: number) =>
  page.locator(".spine-row").nth(n).locator(".spine-row__count");

/** Sets the filter value the way a user's keystroke does and returns the milliseconds until step 1's count text changed. */
export async function timedFilterEdit(page: Page, value: string): Promise<number> {
  return page.evaluate(
    (next) =>
      new Promise<number>((resolve) => {
        const input = document.querySelectorAll<HTMLInputElement>(
          ".pipeline-detail-page__filter-condition-row input",
        );
        const target = document.querySelector(".spine-row .spine-row__count");
        const field = input[input.length - 1];
        if (!field || !target) return resolve(-1);
        const before = target.textContent;
        const observer = new MutationObserver(() => {
          if (target.textContent !== before) {
            observer.disconnect();
            resolve(performance.now() - start);
          }
        });
        observer.observe(target, { childList: true, characterData: true, subtree: true });
        const setter = Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, "value")!.set!;
        const start = performance.now();
        setter.call(field, next);
        field.dispatchEvent(new Event("input", { bubbles: true }));
        setTimeout(() => {
          observer.disconnect();
          resolve(-2);
        }, 2000);
      }),
    value,
  );
}
