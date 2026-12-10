// HEL-2028 design D5: edit mode draws every group at its content-fit height (whole rows) and pushes the items below it
// down; a gesture is converted back to STORED coordinates before anything is staged. Both maps are pure.
//
// Stored `h` of a group is a MINIMUM. The display height is max(stored h, ceil(content rows)). An item's display `y` is
// its stored `y` plus the largest push of any item that sits above it in stored coordinates and overlaps its columns.

export interface EditItem {
  i: string;
  x: number;
  y: number;
  w: number;
  h: number;
  minW?: number;
  minH?: number;
}

/** Content height of each group in grid rows (fractional), keyed by item id. Items without an entry are not groups. */
export type ContentRows = Readonly<Record<string, number>>;

const columnsOverlap = (a: EditItem, b: EditItem) => a.x < b.x + b.w && b.x < a.x + a.w;

/** The display height of `item`: a group's stored h is a floor under its ceiled content height. */
function displayHeight(item: EditItem, contentRows: ContentRows): number {
  const content = contentRows[item.i];
  return content === undefined ? item.h : Math.max(item.h, Math.ceil(content));
}

/** Per item, the downward shift its display `y` gets (>= 0): max over the items above it in stored coordinates that
 *  overlap its columns of (that item's own shift + its growth). Gaps between items are therefore preserved. */
function pushes(
  items: readonly EditItem[],
  contentRows: ContentRows,
): Map<string, { shift: number; growth: number }> {
  const sorted = [...items].sort((a, b) => a.y - b.y || a.x - b.x);
  const out = new Map<string, { shift: number; growth: number }>();
  for (const item of sorted) {
    let shift = 0;
    for (const above of sorted) {
      const known = out.get(above.i);
      if (
        !known ||
        above.i === item.i ||
        above.y + above.h > item.y ||
        !columnsOverlap(above, item)
      )
        continue;
      shift = Math.max(shift, known.shift + known.growth);
    }
    out.set(item.i, { shift, growth: displayHeight(item, contentRows) - item.h });
  }
  return out;
}

/** Forward map: the stored layout as edit mode draws it. Items keep their stored x, w and (non-group) h. */
export function toEditLayout<T extends EditItem>(
  stored: readonly T[],
  contentRows: ContentRows,
): T[] {
  const shifts = pushes(stored, contentRows);
  return stored.map((item) => {
    const p = shifts.get(item.i) as { shift: number; growth: number };
    return p.shift === 0 && p.growth === 0
      ? item
      : { ...item, y: item.y + p.shift, h: item.h + p.growth };
  });
}

const overlaps = (a: EditItem, b: EditItem) =>
  a.x < b.x + b.w && b.x < a.x + a.w && a.y < b.y + b.h && b.y < a.y + a.h;

/**
 * Inverse for the item a gesture moved or resized (`gestureId`): every other item keeps its STORED coordinates; the
 * gesture item's stored `y` is its display `y` minus the push the forward map applies at that position, and a group's
 * stored `h` is unchanged unless the gesture changed its display height (then it is the display height, the user's new
 * minimum). Returns `null` when the converted layout would overlap (free in display coordinates, colliding in stored
 * ones): the caller snaps back and stages nothing, like a `preventCollision` refusal.
 */
export function editToStored<T extends EditItem>(
  stored: readonly T[],
  display: readonly EditItem[],
  gestureId: string,
  contentRows: ContentRows,
): T[] | null {
  const dropped = display.find((d) => d.i === gestureId);
  const before = stored.find((s) => s.i === gestureId);
  if (!dropped || !before) return null;
  const others = stored.filter((s) => s.i !== gestureId);
  const shifts = pushes(others, contentRows);

  // The largest push among items whose display bottom is above the drop and which share its columns.
  let shift = 0;
  for (const o of others) {
    const p = shifts.get(o.i) as { shift: number; growth: number };
    const displayBottom = o.y + p.shift + o.h + p.growth;
    if (displayBottom <= dropped.y && columnsOverlap(o, dropped))
      shift = Math.max(shift, p.shift + p.growth);
  }

  const isGroup = contentRows[gestureId] !== undefined;
  const unchangedHeight = dropped.h === displayHeight(before, contentRows);
  const h = isGroup ? (unchangedHeight ? before.h : dropped.h) : dropped.h;
  const moved: T = { ...before, x: dropped.x, y: dropped.y - shift, w: dropped.w, h };
  const next = stored.map((s) => (s.i === gestureId ? moved : s));
  return next.some((a, i) => next.slice(i + 1).some((b) => overlaps(a, b))) ? null : next;
}
