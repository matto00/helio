// POC: a story handled as ONE block in layout edit mode. Pure functions only. While editing, a story's members are drawn
// as one react-grid-layout item at their stored (whole-row) bounding box; a drag or resize of that item is mapped back
// onto the members' own integer positions before anything reaches the save path, so the stored layout only ever holds
// real per-panel items and the story stays derived from them (as it is in view mode, and as HEL-2028's explicit groups
// will replace).

import type { StoryBox, StoryGroup } from "./storyGroups";

/** A react-grid-layout item as far as these functions care. */
export interface GridItem {
  i: string;
  x: number;
  y: number;
  w: number;
  h: number;
  minW?: number;
  minH?: number;
}

/**
 * Maps a coordinate of the old box onto the new one: the box's edges land on the new box's edges, everything between
 * scales proportionally and rounds to a whole grid unit. Members that touched still touch (a shared edge maps to one
 * value), and a member's own edges keep their order.
 */
function mapEdge(v: number, from: number, fromSize: number, to: number, toSize: number): number {
  return to + Math.round(((v - from) * toSize) / fromSize);
}

/** Every member item moved (translated, and scaled when the box changed size) from `box` into `next`. */
export function placeMembers<T extends GridItem>(
  members: readonly T[],
  box: StoryBox,
  next: StoryBox,
): T[] {
  return members.map((m) => {
    const x0 = mapEdge(m.x, box.x, box.w, next.x, next.w);
    const x1 = mapEdge(m.x + m.w, box.x, box.w, next.x, next.w);
    const y0 = mapEdge(m.y, box.y, box.h, next.y, next.h);
    const y1 = mapEdge(m.y + m.h, box.y, box.h, next.y, next.h);
    return { ...m, x: x0, y: y0, w: x1 - x0, h: y1 - y0 };
  });
}

/** True when every placed member is at least its own minimum size (`minW`/`minH`, else 1). */
export function membersFit(placed: readonly GridItem[]): boolean {
  return placed.every((m) => m.w >= Math.max(1, m.minW ?? 1) && m.h >= Math.max(1, m.minH ?? 1));
}

/**
 * The smallest box width and height the composite may be resized to: below them some member would be scaled under its
 * own minimum. Found by walking down from the stored size, so every size from the result up to the stored one is valid
 * (rounding is not monotone, so the first failure stops the walk). Larger boxes always fit.
 */
export function compositeMinSize(
  members: readonly GridItem[],
  box: StoryBox,
): { minW: number; minH: number } {
  let minW = box.w;
  for (let w = box.w - 1; w >= 1; w--) {
    if (!membersFit(placeMembers(members, box, { ...box, w }))) break;
    minW = w;
  }
  let minH = box.h;
  for (let h = box.h - 1; h >= 1; h--) {
    if (!membersFit(placeMembers(members, box, { ...box, h }))) break;
    minH = h;
  }
  return { minW, minH };
}

/** The edit-mode items of one breakpoint: each story's members replaced by one movable, resizable item at their box. */
export function compositeEditItems<T extends GridItem>(
  items: readonly T[],
  groups: readonly StoryGroup[],
): GridItem[] {
  const memberIds = new Set(groups.flatMap((g) => g.memberIds));
  const byId = new Map(items.map((item) => [item.i, item]));
  const composites = groups.map((g) => {
    const members = g.memberIds.map((id) => byId.get(id)).filter((m): m is T => m !== undefined);
    return { i: g.key, ...g.box, ...compositeMinSize(members, g.box) };
  });
  return [...items.filter((item) => !memberIds.has(item.i)), ...composites];
}

/**
 * The inverse, for what react-grid-layout reports while editing: every composite item is replaced by its members at
 * their new integer positions (`placeMembers`), and every other item passes through. A composite that would put a member
 * under its minimum keeps its old size (it is only moved). No story key survives: the result names real panels only.
 * `memberItems` are the members' stored items at this breakpoint (with their minimums).
 */
export function expandCompositeItems<T extends GridItem>(
  reported: readonly T[],
  groups: readonly StoryGroup[],
  memberItems: ReadonlyMap<string, GridItem>,
): GridItem[] {
  const groupByKey = new Map(groups.map((g) => [g.key, g]));
  const out: GridItem[] = [];
  for (const item of reported) {
    const group = groupByKey.get(item.i);
    if (!group) {
      out.push(item);
      continue;
    }
    const members = group.memberIds
      .map((id) => memberItems.get(id))
      .filter((m): m is GridItem => m !== undefined);
    const next = { x: item.x, y: item.y, w: item.w, h: item.h };
    let placed = placeMembers(members, group.box, next);
    if (!membersFit(placed)) {
      placed = placeMembers(members, group.box, { ...next, w: group.box.w, h: group.box.h });
    }
    out.push(...placed);
  }
  return out;
}
