import type { Page } from "@playwright/test";

// Per-frame sampling of a chart's entrance animation, for e2e/hel1566-chart-entrance.spec.ts. An init script records, on every
// animation frame, how far each chart has grown: the tallest bar of a bar chart, the clip width of a line. A chart whose
// entrance plays once only ever grows; one that is torn down and drawn again drops back to 0 after it had grown.

export interface EntranceSample {
  /** The metric each frame, -1 while the chart has nothing of that kind drawn. */
  frames: number[];
}

/** Registers the sampler for the article whose text contains `title`; call BEFORE the navigation it should watch. */
export async function recordEntrance(page: Page, title: string, kind: "bar" | "line") {
  await page.addInitScript(
    ([t, k]) => {
      const w = window as unknown as {
        __entrance?: Record<string, { frames: number[] }>;
      };
      w.__entrance ??= {};
      const log: { frames: number[] } = { frames: [] };
      w.__entrance[t] = log;
      type Zr = {
        storage: { getDisplayList(update: boolean): unknown[] };
      };
      type Chart = { getZr(): Zr };
      const instanceOf = (canvas: Element): Chart | null => {
        let host: Element | null = canvas;
        while (host) {
          const key = Object.keys(host).find((x) => x.startsWith("__reactFiber$"));
          let f = key ? (host as unknown as Record<string, unknown>)[key] : null;
          while (f) {
            const node = f as {
              stateNode?: { getEchartsInstance?: () => Chart };
              return?: unknown;
            };
            if (node.stateNode && typeof node.stateNode.getEchartsInstance === "function") {
              return node.stateNode.getEchartsInstance();
            }
            f = node.return;
          }
          host = host.parentElement;
        }
        return null;
      };
      type El = {
        type?: string;
        shape?: { width?: number; height?: number };
        getClipPath?: () => { shape?: { width?: number } } | undefined;
        parent?: El;
      };
      /** The line's reveal: the clip width on the polyline or the nearest group above it that has one. */
      const clipWidth = (e: El): number => {
        for (let n: El | undefined = e; n; n = n.parent) {
          const c = n.getClipPath?.();
          if (c) return Math.round(c.shape?.width ?? 0);
        }
        return 0;
      };
      const tick = () => {
        const article = [...document.querySelectorAll("article")].find((a) =>
          a.textContent?.includes(t),
        );
        const canvas = article?.querySelector("canvas");
        const chart = canvas ? instanceOf(canvas) : null;
        if (chart) {
          const list = chart.getZr().storage.getDisplayList(false) as El[];
          const values =
            k === "bar"
              ? list
                  .filter(
                    (e) =>
                      e.type === "rect" && (e.shape?.width ?? 0) > 20 && (e.shape?.width ?? 0) < 90,
                  )
                  .map((e) => Math.round(Math.abs(e.shape?.height ?? 0)))
              : list.filter((e) => e.type?.includes("polyline")).map(clipWidth);
          log.frames.push(Math.max(-1, ...values));
        }
        requestAnimationFrame(tick);
      };
      requestAnimationFrame(tick);
    },
    [title, kind] as const,
  );
}

export async function readEntrance(page: Page, title: string): Promise<EntranceSample> {
  return page.evaluate((t) => {
    const log = (window as unknown as { __entrance: Record<string, { frames: number[] }> })
      .__entrance[t];
    return { frames: log.frames };
  }, title);
}

/** The frame at which the metric first dropped well below its peak after having grown, or -1 if it never did. */
export function dropFrame(frames: number[]): number {
  let peak = 0;
  for (const [i, v] of frames.entries()) {
    if (v > peak) peak = v;
    if (peak > 20 && v >= 0 && v < peak * 0.8) return i;
  }
  return -1;
}
