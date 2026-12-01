import type { Page } from "@playwright/test";

/** HEL-1908: one cell's rect, from a single `getBoundingClientRect()`. */
export interface CellBox {
  x: number;
  y: number;
  width: number;
  height: number;
}

interface Snapshot {
  boxes: Record<string, CellBox | null>;
  /** CSSTransitions running on `.react-grid-item`s, read AFTER the rects in the same evaluate. */
  running: number;
}

/**
 * HEL-1908 -- read grid cell geometry only once it is SETTLED.
 *
 * Why not one `boundingBox()` per cell: every `.panel-grid > .react-grid-item` has a `transform/width/height`
 * transition, and a width commit (`--panel-grid-processed-width`) is followed one effect flush later by the layout
 * sync that starts it. Reading cells one round trip at a time can straddle that transition (`out` before the move,
 * `md` after it), which is the CI flake. So all requested cells are read in ONE `page.evaluate` (one frame), and the
 * read is accepted only when a second consecutive snapshot is identical AND no CSSTransition runs on a grid item.
 * `getAnimations()` is called in the same evaluate, after the rects: the rect read forces the style recalc that
 * starts any pending transition, so a transition that has not started yet cannot be missed.
 *
 * Bounded: after `timeoutMs` it throws, naming the last two snapshots.
 */
export async function settledCellBoxes<K extends string>(
  page: Page,
  ids: Record<K, string>,
  { timeoutMs = 10_000, intervalMs = 50 }: { timeoutMs?: number; intervalMs?: number } = {},
): Promise<Record<K, CellBox>> {
  const entries = Object.entries(ids) as [K, string][];
  const panelIds = entries.map(([, id]) => id);
  const read = (): Promise<Snapshot> =>
    page.evaluate((list) => {
      const boxes: Record<string, { x: number; y: number; width: number; height: number } | null> =
        {};
      for (const id of list) {
        const el = document.querySelector(`[data-panel-id="${id}"]`);
        if (!el) {
          boxes[id] = null;
          continue;
        }
        const r = el.getBoundingClientRect();
        boxes[id] = { x: r.x, y: r.y, width: r.width, height: r.height };
      }
      const running = document
        .getAnimations()
        .filter(
          (a) =>
            a instanceof CSSTransition &&
            (a.effect as KeyframeEffect | null)?.target instanceof HTMLElement &&
            ((a.effect as KeyframeEffect).target as HTMLElement).classList.contains(
              "react-grid-item",
            ) &&
            a.playState === "running",
        ).length;
      return { boxes, running };
    }, panelIds);
  const deadline = Date.now() + timeoutMs;
  let previous: Snapshot | null = null;
  let current: Snapshot | null = null;
  while (Date.now() < deadline) {
    current = await read();
    const complete = panelIds.every((id) => current!.boxes[id] !== null);
    if (
      previous !== null &&
      complete &&
      current.running === 0 &&
      previous.running === 0 &&
      JSON.stringify(previous.boxes) === JSON.stringify(current.boxes)
    ) {
      return Object.fromEntries(entries.map(([key, id]) => [key, current!.boxes[id]!])) as Record<
        K,
        CellBox
      >;
    }
    previous = current;
    await page.waitForTimeout(intervalMs);
  }
  throw new Error(
    `grid cells never settled within ${timeoutMs}ms; last two snapshots: ${JSON.stringify(previous)} then ${JSON.stringify(current)}`,
  );
}
