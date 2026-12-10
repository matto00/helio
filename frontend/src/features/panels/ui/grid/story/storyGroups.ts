// POC (flat-panels redesign): display-time "story" grouping. Adjacent panels that share a title are drawn as one
// composite panel in view mode. Pure functions only; no store, layout or server state is touched. A hardened version
// (explicit panel groups in the data model) replaces this module later, so it is self-contained and easy to delete.

import type { DashboardLayoutItem } from "../../../../dashboards/types/dashboard";
import type { Panel } from "../../../types/panel";
import { STORY_ROLE_RANK, storyRole } from "./storyPlan";
import type { StoredGroupInfo } from "./storedGroups";

/** Titles that never merge: empty, or a server/client default. Takes a `normalizeStoryTitle` result. */
function isDefaultTitle(normalized: string): boolean {
  return (
    normalized === "" ||
    normalized === "untitled" ||
    normalized === "untitled panel" ||
    normalized === "new panel"
  );
}

export interface StoryBox {
  x: number;
  y: number;
  w: number;
  h: number;
}

export interface StoryGroup {
  /** Stable RGL item key for the composite (`story:` + the first member id in layout reading order). */
  key: string;
  /** `normalizeStoryTitle` of the shared title; keys the arrangement preference. */
  normalizedTitle: string;
  /** The shared title as the first member (reading order) spells it. */
  title: string;
  /** Members in composite order: content rank, then reading order (y, then x). */
  memberIds: string[];
  /** Members in layout reading order (y, then x). */
  readingOrderIds: string[];
  /** Bounding box of the members' layout items (a stored group: its own layout item). */
  box: StoryBox;
  /** Set only for a stored `group` panel (HEL-2028); automatic same-title groups leave it unset. */
  stored?: StoredGroupInfo;
}

/** Trim, case-fold and collapse internal whitespace. */
export function normalizeStoryTitle(title: string): string {
  return title.trim().replace(/\s+/g, " ").toLocaleLowerCase();
}

/** Output kinds as far as the grouping cares; anything unknown (not loaded yet) ranks with "other". */
export type StoryOutputKind = string | undefined;

/** Composite order: image 0, chart/metric 1, markdown/text 2, table 3, anything else 4. */
export function storyContentRank(panel: Panel, outputKind?: StoryOutputKind): number {
  return STORY_ROLE_RANK[storyRole(panel, outputKind)];
}

function overlaps(a0: number, a1: number, b0: number, b1: number): boolean {
  return a0 < b1 && b0 < a1;
}

/** Side by side (shared row band, touching edges) or stacked (shared column band, touching edges). */
export function areStoryAdjacent(a: StoryBox, b: StoryBox): boolean {
  const rowBand = overlaps(a.y, a.y + a.h, b.y, b.y + b.h);
  const colBand = overlaps(a.x, a.x + a.w, b.x, b.x + b.w);
  const touchX = a.x + a.w === b.x || b.x + b.w === a.x;
  const touchY = a.y + a.h === b.y || b.y + b.h === a.y;
  return (rowBand && touchX) || (colBand && touchY);
}

function boundingBox(items: StoryBox[]): StoryBox {
  const x = Math.min(...items.map((i) => i.x));
  const y = Math.min(...items.map((i) => i.y));
  const right = Math.max(...items.map((i) => i.x + i.w));
  const bottom = Math.max(...items.map((i) => i.y + i.h));
  return { x, y, w: right - x, h: bottom - y };
}

function intersects(a: StoryBox, b: StoryBox): boolean {
  return overlaps(a.x, a.x + a.w, b.x, b.x + b.w) && overlaps(a.y, a.y + a.h, b.y, b.y + b.h);
}

const readingOrder = (a: StoryBox, b: StoryBox) => a.y - b.y || a.x - b.x;

/**
 * The story groups of one breakpoint's layout. A group is 2+ panels with the same normalized (non-default) title,
 * chained transitively by adjacency, whose bounding box holds no other panel. Panels without a layout item are ignored.
 * `outputKindOf` supplies an Output panel's kind for ordering only (unknown ranks last).
 */
export function computeStoryGroups(
  panels: readonly Panel[],
  items: readonly DashboardLayoutItem[],
  outputKindOf: (panel: Panel) => StoryOutputKind = () => undefined,
): StoryGroup[] {
  const itemById = new Map(items.map((item) => [item.panelId, item]));
  const placed = panels.filter((panel) => itemById.has(panel.id));
  const byTitle = new Map<string, Panel[]>();
  for (const panel of placed) {
    const norm = normalizeStoryTitle(panel.title);
    if (isDefaultTitle(norm)) continue;
    byTitle.set(norm, [...(byTitle.get(norm) ?? []), panel]);
  }

  const groups: StoryGroup[] = [];
  for (const [normalizedTitle, candidates] of byTitle) {
    if (candidates.length < 2) continue;
    // Connected components under adjacency (BFS; candidate sets are tiny).
    const seen = new Set<string>();
    for (const start of candidates) {
      if (seen.has(start.id)) continue;
      const component: Panel[] = [];
      const queue = [start];
      seen.add(start.id);
      while (queue.length > 0) {
        const current = queue.shift() as Panel;
        component.push(current);
        const box = itemById.get(current.id) as DashboardLayoutItem;
        for (const other of candidates) {
          if (seen.has(other.id)) continue;
          if (areStoryAdjacent(box, itemById.get(other.id) as DashboardLayoutItem)) {
            seen.add(other.id);
            queue.push(other);
          }
        }
      }
      if (component.length < 2) continue;
      const memberSet = new Set(component.map((p) => p.id));
      const box = boundingBox(component.map((p) => itemById.get(p.id) as DashboardLayoutItem));
      const foreign = items.some((item) => !memberSet.has(item.panelId) && intersects(item, box));
      if (foreign) continue;
      const inReadingOrder = [...component].sort((a, b) =>
        readingOrder(itemById.get(a.id) as StoryBox, itemById.get(b.id) as StoryBox),
      );
      const ordered = [...inReadingOrder].sort(
        (a, b) => storyContentRank(a, outputKindOf(a)) - storyContentRank(b, outputKindOf(b)),
      );
      groups.push({
        key: `story:${inReadingOrder[0].id}`,
        normalizedTitle,
        title: inReadingOrder[0].title.trim(),
        memberIds: ordered.map((p) => p.id),
        readingOrderIds: inReadingOrder.map((p) => p.id),
        box,
      });
    }
  }
  return groups.sort((a, b) => readingOrder(a.box, b.box));
}

/**
 * The EXACT (fractional) grid height an item needs to be `contentPx` tall, no whole-row rounding. RGL 2.2.4 places an
 * item at `top = round((rowHeight + marginY) * y)` and sizes it `round(h * rowHeight + (h - 1) * marginY)`, then
 * corrects the height so the next unit boundary `round((rowHeight + marginY) * (y + h))` sits exactly `marginY` below
 * it (`calcGridItemWHPx` / `calcGridItemPosition`, dist/chunk-76RTO6EO.mjs:6-56). So with
 * `h = (px + marginY) / (rowHeight + marginY)` for a whole `px` the item is exactly `px` tall wherever `y` falls, and
 * an item at `y + h` starts exactly one `marginY` gap below it. `contentPx` is rounded UP to a whole pixel so the content
 * is never clipped. Derived, view-mode layouts only: never persisted.
 */
export function gridUnitsForHeight(contentPx: number, rowHeight: number, marginY: number): number {
  return (Math.max(1, Math.ceil(contentPx)) + marginY) / (rowHeight + marginY);
}

export interface StoryGridItem extends StoryBox {
  i: string;
}

/**
 * Re-flows a layout after some items change height (a story composite takes its content's exact, possibly fractional,
 * height, which may be less or more than its members' bounding box). Column-aware: an item moves by exactly the change of whatever is directly
 * above it IN ITS OWN COLUMNS, keeping its original gap to that, so a shorter composite pulls the items under it up, a
 * taller one pushes them down, and an item in other columns never moves. An item under several (a composite beside a
 * tall regular panel) lands under the lowest of them. x and w never change, so every item stays on its grid columns;
 * y and h are exact (fractional below a measured story), so an item lands exactly one grid gap under the story's
 * content. Items are placed top-down by original y, so each item's "above" set is already placed. Returns new item
 * objects in the caller's order (inputs untouched).
 */
export function reflowColumns<T extends StoryGridItem>(
  items: readonly T[],
  heights: ReadonlyMap<string, number>,
): T[] {
  const placed = new Map<T, T>();
  for (const orig of [...items].sort(readingOrder)) {
    const next = { ...orig, h: heights.get(orig.i) ?? orig.h };
    let origAbove = 0;
    let newAbove = 0;
    for (const [before, after] of placed) {
      if (!overlaps(before.x, before.x + before.w, orig.x, orig.x + orig.w)) continue;
      if (before.y + before.h > orig.y) continue; // not above (a valid layout has no column-overlapping pair beside)
      origAbove = Math.max(origAbove, before.y + before.h);
      newAbove = Math.max(newAbove, after.y + after.h);
    }
    next.y = newAbove + (orig.y - origAbove);
    placed.set(orig, next);
  }
  return items.map((item) => placed.get(item) as T);
}

export type StoryStackEntry =
  | { kind: "panel"; key: string; panel: Panel }
  | { kind: "story"; key: string; group: StoryGroup; members: Panel[] };

/**
 * A single-column stack (the phone stack, the public share list) with each story merged into ONE entry: `ordered` is
 * the stack's own panel order, `groups` the story groups of the layout it orders by. A story takes the place of its
 * first member in that order; its other members are dropped from the list; members come in `group.memberIds` order.
 */
export function storyStackEntries(
  ordered: readonly Panel[],
  groups: readonly StoryGroup[],
): StoryStackEntry[] {
  const byId = new Map(ordered.map((p) => [p.id, p]));
  const groupOf = new Map<string, StoryGroup>();
  for (const group of groups) for (const id of group.memberIds) groupOf.set(id, group);
  const emitted = new Set<string>();
  const entries: StoryStackEntry[] = [];
  for (const panel of ordered) {
    const group = groupOf.get(panel.id);
    if (!group) {
      entries.push({ kind: "panel", key: panel.id, panel });
      continue;
    }
    if (emitted.has(group.key)) continue;
    emitted.add(group.key);
    const members = group.memberIds.map((id) => byId.get(id)).filter((p): p is Panel => !!p);
    entries.push({ kind: "story", key: group.key, group, members });
  }
  return entries;
}
