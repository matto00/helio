import { expect, type Page } from "@playwright/test";

import { isBackgroundRead } from "../backgroundReads";

// HEL-1789: the shared half of e2e/hel1684-draft-structural-*.spec.ts, moved here verbatim (only `export` added) when the
// spec was split so CI's file-level sharding can place the parts on different legs. The rationale comment that opened the
// spec follows.

// HEL-1684: the step structure actions (add, insert, duplicate, "+ lane", Move up/down, drag) are DRAFT entries while a
// pipeline draft is open. Each one, with a draft already open: is enabled, sends no step write (and no request carrying a
// client id), shows the new structure with draft counts, and Save & run then sends ONE `draft/save` whose body carries the
// client id(s); after a reload the saved structure equals the structure the draft showed. Discard restores the saved
// pipeline with no request. Desktop runs in light, the 375px phone in dark; one desktop-dark and one phone-light smoke
// cover the other two theme/size pairs. Every wait is a readiness signal (an aria-current row, a loaded row count).

export const CSRF = { "X-Helio-Requested-With": "1" };
export const AUTH = { prefix: "hel1684", displayName: "HEL-1684", domain: "example.test" } as const;
export const KEPT_DRAFT_PREFIX = "helio.pipelineDraft.";

export const FILTER = "Filter rows";
export const SORT = "Sort rows";
export const COMPUTE = "Compute column";
export const LIMIT = "Limit rows";

export type Viewport = "desktop" | "phone";
export type Theme = "light" | "dark";

export interface Seeded {
  pipelineId: string;
  stepIds: string[];
  email: string;
}

export async function post<T>(page: Page, url: string, data: unknown): Promise<T> {
  const res = await page.request.post(url, { data, headers: CSRF });
  expect(res.status(), `${url} ${await res.text()}`).toBeLessThan(300);
  return (await res.json()) as T;
}

export interface SeedOptions {
  /** A "+ lane" step hanging off step 1 (a rename), so step 1 has a tail. */
  tail?: boolean;
}

/** 14 rows; filter >= 260 keeps all 14. Steps: filter, sort, compute (a trunk of three). */
export async function seed(page: Page, email: string, options: SeedOptions = {}): Promise<Seeded> {
  const rows = Array.from({ length: 14 }, (_, i) => [
    `2026-09-${String(i + 10).padStart(2, "0")}`,
    i % 5 === 0 ? "failed" : "success",
    260 + i * 7,
  ]);
  const source = await post<{ id: string }>(page, "/api/data-sources", {
    name: "hel1684-src-runs",
    type: "static",
    columns: [
      { name: "date", type: "string" },
      { name: "status", type: "string" },
      { name: "duration_s", type: "integer" },
    ],
    rows,
  });
  const pipeline = await post<{ id: string }>(page, "/api/pipelines", {
    name: "hel1684-pipe-runs",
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
  if (options.tail) {
    const tail = await step(
      "rename",
      { renames: { status: "state" } },
      { parentStepId: filter.id, attachAsTail: true },
    );
    stepIds.push(tail.id);
  }
  await post(page, `/api/pipelines/${pipeline.id}/run`, {});
  return { pipelineId: pipeline.id, stepIds, email };
}

export interface Api {
  stop: () => string[];
  bodies: () => { url: string; method: string; body: string | null }[];
}

/** Everything the page asks of /api (any method) from now until `stop` is called. */
export function recordApi(page: Page): Api {
  const log: string[] = [];
  const full: { url: string; method: string; body: string | null }[] = [];
  const onRequest = (r: { method(): string; url(): string; postData(): string | null }) => {
    const { pathname, search } = new URL(r.url());
    if (!pathname.startsWith("/api/") || isBackgroundRead(r.method(), r.url())) return;
    log.push(`${r.method()} ${pathname}${search}`);
    full.push({ url: pathname + search, method: r.method(), body: r.postData() });
  };
  page.on("request", onRequest);
  return {
    stop: () => {
      page.off("request", onRequest);
      return log;
    },
    bodies: () => full,
  };
}

/** A step write: any non-GET to a step route, or ANY request that names a client id (`draft-...`). */
export function stepWrites(log: string[]): string[] {
  return log.filter(
    (r) =>
      (!r.startsWith("GET ") && /\/(pipeline-steps|steps)(\/|$|\?)/.test(r)) ||
      /draft-[0-9a-z]/.test(r.replace(/\/draft\/save|\/draft-preview/g, "")),
  );
}
