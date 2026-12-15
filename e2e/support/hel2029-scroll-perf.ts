import type { Page } from "@playwright/test";

// HEL-2151: long-task measurement of one scroll of the 500-row pinned table, attributed to the scroll window only.
//
// The old check installed a `longtask` observer after load and failed on ANY long task until 500 ms after the scroll.
// CI probes (openspec/changes/fix-hel2029-background-e2e-flakes/measurements.md section 3) show a cold page load runs
// 7-8 long tasks of 50-130 ms each, the last up to about 6 s after navigation on a 4-vCPU runner, on a plain board as
// much as on a gradient one, and none inside the scroll window. A load task that landed after the observer started
// (53, 53 and 93 ms in the failing runs) was counted as a scroll cost. This measurement waits for the main thread to go
// quiet and counts only the tasks that overlap the scroll.

export const LONG_TASK_BUDGET_MS = 50;
const QUIET_MS = 1_000;
const QUIET_CEILING_MS = 20_000;
const PASSES = 3;
/** A task that began before the scroll but is still running when it starts blocks its first frames too. */
const WINDOW_TAIL_MS = 100;

export interface LongTask {
  start: number;
  dur: number;
}

/** Records every long task from navigation start (call before `page.goto`). */
export async function recordLongTasks(page: Page): Promise<void> {
  await page.addInitScript(() => {
    const w = window as unknown as { __longTasks: { start: number; dur: number }[] };
    w.__longTasks = [];
    new PerformanceObserver((list) => {
      for (const e of list.getEntries())
        w.__longTasks.push({ start: e.startTime, dur: e.duration });
    }).observe({ type: "longtask", buffered: true });
  });
}

/** Resolves once no long task has ended for `QUIET_MS`, or after `QUIET_CEILING_MS` (the passes then report whatever
 *  still runs, which the window attribution keeps out of the scroll unless it overlaps it). */
export async function waitForQuietMainThread(page: Page): Promise<number> {
  return page.evaluate(
    async ({ quiet, ceiling }) => {
      const w = window as unknown as { __longTasks: { start: number; dur: number }[] };
      const started = performance.now();
      for (;;) {
        const last = w.__longTasks.reduce((m, t) => Math.max(m, t.start + t.dur), 0);
        const now = performance.now();
        if (now - Math.max(last, started) >= quiet || now - started >= ceiling)
          return now - started;
        await new Promise((r) => setTimeout(r, 100));
      }
    },
    { quiet: QUIET_MS, ceiling: QUIET_CEILING_MS },
  );
}

export interface ScrollPass {
  moved: number;
  rows: number;
  /** Longest long task overlapping the scroll window (0 when none). */
  maxMs: number;
  tasks: LongTask[];
}

/** Scrolls the table's scrolling ancestor top to bottom in 120 px steps, one per frame, and returns the long tasks that
 *  overlapped that window. */
export async function scrollPass(page: Page, scrollerSelector: string): Promise<ScrollPass> {
  const run = await page
    .locator(scrollerSelector)
    .first()
    .evaluate(async (el) => {
      let target: HTMLElement | null = el as HTMLElement;
      while (target && target.scrollHeight <= target.clientHeight + 1)
        target = target.parentElement;
      const rows = document.querySelectorAll("tbody tr").length;
      if (!target) return { moved: 0, rows, from: 0, to: 0 };
      target.scrollTop = 0;
      await new Promise((r) => requestAnimationFrame(() => r(null)));
      const from = performance.now();
      for (let y = 0; y <= target.scrollHeight; y += 120) {
        target.scrollTop = y;
        await new Promise((r) => requestAnimationFrame(() => r(null)));
      }
      return { moved: target.scrollTop, rows, from, to: performance.now() };
    });
  await page.waitForTimeout(300);
  const all = await page.evaluate(() =>
    (window as unknown as { __longTasks: { start: number; dur: number }[] }).__longTasks.slice(),
  );
  const tasks = all.filter(
    (t) => t.start + t.dur >= run.from && t.start <= run.to + WINDOW_TAIL_MS,
  );
  return {
    moved: run.moved,
    rows: run.rows,
    maxMs: Math.round(Math.max(0, ...tasks.map((t) => t.dur))),
    tasks,
  };
}

/** The statistic the spec asserts on: the median of the per-pass maxima over `PASSES` passes. One stray task cannot fail
 *  it; a cost paid on every scroll (a per-frame block over the budget) fails it on every pass. */
export async function medianScrollLongTask(
  page: Page,
  scrollerSelector: string,
): Promise<{ median: number; passes: ScrollPass[] }> {
  const passes: ScrollPass[] = [];
  for (let i = 0; i < PASSES; i++) passes.push(await scrollPass(page, scrollerSelector));
  const sorted = passes.map((p) => p.maxMs).sort((a, b) => a - b);
  return { median: sorted[Math.floor(sorted.length / 2)], passes };
}
