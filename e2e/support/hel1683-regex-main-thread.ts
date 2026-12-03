import { expect, type Locator, type Page } from "@playwright/test";

const CSRF = { "X-Helio-Requested-With": "1" };
export const AUTH = { prefix: "hel1683", displayName: "HEL-1683", domain: "example.test" } as const;
export const SAMPLE_URL = /\/api\/data-sources\/[^/]+\/sample(\?.*)?$/;
const CELL = `${"a".repeat(28)}!`;
// The saved pattern matches nothing (out is empty); the control matches, so its out value can only come from a client run.
const SAVED_PATTERN = "(x)";
// Two rows keep the SERVER side of the probe deterministic: the Scala engine needs ~0.37 s per cell for the probe pattern
// (measured, 1.57 s for five cells, too close to its 2 s per-step budget under parallel load), so two cells leave >2.5x margin.
const ROW_COUNT = 2;
export const LONG_TASK_BOUND_MS = 100;

async function post<T>(page: Page, url: string, data: unknown): Promise<T> {
  const res = await page.request.post(url, { data, headers: CSRF });
  expect(res.status(), `${url} ${await res.text()}`).toBeLessThan(300);
  return (await res.json()) as T;
}

export async function seed(page: Page, cell = CELL, rowCount = ROW_COUNT): Promise<string> {
  const source = await post<{ id: string }>(page, "/api/data-sources", {
    name: "hel1683-src",
    type: "static",
    columns: [{ name: "text", type: "string" }],
    rows: Array.from({ length: rowCount }, () => [cell]),
  });
  const pipeline = await post<{ id: string }>(page, "/api/pipelines", {
    name: "hel1683-pipe",
    roots: [{ sourceId: source.id }],
  });
  await post(page, `/api/pipelines/${pipeline.id}/steps`, {
    type: "stringops",
    config: {
      operation: "extractRegex",
      field: "text",
      outputColumn: "out",
      pattern: SAVED_PATTERN,
    },
  });
  await post(page, `/api/pipelines/${pipeline.id}/run`, {});
  return pipeline.id;
}

/** One Long Animation Frame, reduced to what attributes a long task (HEL-1808). */
interface Loaf {
  at: number;
  dur: number;
  blocking: number;
  render: number;
  styleLayout: number;
  scripts: string[];
}

/** Installs a long-task (and Long Animation Frame) observer for one window. */
export async function startLongTaskWindow(page: Page): Promise<void> {
  await page.evaluate(() => {
    const w = window as unknown as {
      __hel1683: number[];
      __hel1683Obs?: PerformanceObserver;
      __hel1683Loaf: unknown[];
      __hel1683LoafObs?: PerformanceObserver;
      __hel1683T0: number;
    };
    w.__hel1683Obs?.disconnect();
    w.__hel1683LoafObs?.disconnect();
    w.__hel1683 = [];
    w.__hel1683Loaf = [];
    w.__hel1683T0 = performance.timeOrigin + performance.now();
    const obs = new PerformanceObserver((list) => {
      for (const e of list.getEntries()) w.__hel1683.push(e.duration);
    });
    obs.observe({ type: "longtask", buffered: false });
    w.__hel1683Obs = obs;
    try {
      const loafObs = new PerformanceObserver((list) => {
        for (const e of list.getEntries()) {
          const x = e as unknown as {
            startTime: number;
            duration: number;
            blockingDuration: number;
            renderStart: number;
            styleAndLayoutStart: number;
            scripts: {
              invoker: string;
              sourceURL: string;
              sourceFunctionName: string;
              duration: number;
            }[];
          };
          w.__hel1683Loaf.push({
            at: performance.timeOrigin + x.startTime,
            dur: x.duration,
            blocking: x.blockingDuration,
            render: x.renderStart > 0 ? x.startTime + x.duration - x.renderStart : 0,
            styleLayout:
              x.styleAndLayoutStart > 0 ? x.startTime + x.duration - x.styleAndLayoutStart : 0,
            scripts: x.scripts.map(
              (sc) =>
                `${sc.invoker}|${sc.sourceURL.replace(/^.*\//, "")}:${sc.sourceFunctionName}|${sc.duration.toFixed(0)}`,
            ),
          });
        }
      });
      loafObs.observe({ type: "long-animation-frame", buffered: false });
      w.__hel1683LoafObs = loafObs;
    } catch {
      // Long Animation Frames are Chromium-only diagnostics; the longtask bound does not depend on them.
    }
  });
}

export interface WindowReading {
  longest: number;
  all: number[];
  loaf: Loaf[];
  t0: number;
}

export async function longestTask(page: Page): Promise<WindowReading> {
  // takeRecords() flushes tasks the observer has not yet delivered.
  return page.evaluate(() => {
    const w = window as unknown as {
      __hel1683: number[];
      __hel1683Obs: PerformanceObserver;
      __hel1683Loaf: Loaf[];
      __hel1683LoafObs?: PerformanceObserver;
      __hel1683T0: number;
    };
    for (const e of w.__hel1683Obs.takeRecords()) w.__hel1683.push(e.duration);
    return {
      longest: Math.max(0, ...w.__hel1683),
      all: [...w.__hel1683],
      loaf: [...w.__hel1683Loaf],
      t0: w.__hel1683T0,
    };
  });
}

/** The text of every body cell in the `out` column of the rows table inside `rows`. */
export async function outColumnCells(rows: Locator): Promise<string[]> {
  return rows.locator("table").evaluate((table) => {
    const heads = Array.from(table.querySelectorAll("thead th"), (th) =>
      (th.firstChild?.textContent ?? "").trim(),
    );
    const col = heads.findIndex((h) => h === "out");
    if (col < 0) throw new Error(`no out column among: ${heads.join(", ")}`);
    return Array.from(table.querySelectorAll("tbody tr"), (tr) => {
      const cell = tr.children[col];
      return cell ? (cell.textContent ?? "").trim() : "<missing>";
    });
  });
}

export interface ApiTimeline {
  stop: () => string[];
  /** Responses that landed in the window, as `METHOD path@ms-since-window-start`. */
  timeline: (t0: number) => string;
}

export function recordApi(page: Page): ApiTimeline {
  const log: string[] = [];
  const responses: { label: string; at: number }[] = [];
  const onRequest = (r: { method(): string; url(): string }) => {
    const { pathname } = new URL(r.url());
    if (pathname.startsWith("/api/")) log.push(`${r.method()} ${pathname}`);
  };
  const onResponse = (r: { url(): string; request(): { method(): string } }) => {
    const { pathname } = new URL(r.url());
    if (pathname.startsWith("/api/"))
      responses.push({ label: `${r.request().method()} ${pathname}`, at: Date.now() });
  };
  page.on("request", onRequest);
  page.on("response", onResponse);
  return {
    stop: () => {
      page.off("request", onRequest);
      page.off("response", onResponse);
      return log;
    },
    timeline: (t0) =>
      responses.map((x) => `${x.label}@${(x.at - t0).toFixed(0)}ms`).join(", ") || "none",
  };
}
