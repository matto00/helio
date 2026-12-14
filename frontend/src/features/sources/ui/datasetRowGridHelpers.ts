export interface ActiveCell {
  rowId: string;
  columnKey: string;
}

/** HEL-2133: the active cell as RENDERED -- the stored cell while its row and column still exist, else the first
 *  row's first column, else `null`. Derived during render so the very commit that first shows rows (or a new page)
 *  already carries exactly one roving tab stop, instead of waiting for a passive effect to set state. */
export function resolveActiveCell(
  stored: ActiveCell | null,
  rows: readonly { id: string }[],
  fields: readonly { name: string }[],
): ActiveCell | null {
  if (rows.length === 0 || fields.length === 0) return null;
  if (
    stored &&
    rows.some((r) => r.id === stored.rowId) &&
    fields.some((f) => f.name === stored.columnKey)
  ) {
    return stored;
  }
  return { rowId: rows[0].id, columnKey: fields[0].name };
}

/** Row key used internally to smuggle a row's identity through `DataGrid`'s plain
 *  `Record<string, unknown>` row shape without colliding with a declared field named `__rowId`. */
export const ROW_ID_KEY = "__datasetRowId";

export function cellKey(rowId: string, columnKey: string): string {
  return `${rowId}:${columnKey}`;
}

// design.md Decision 0 / tasks.md 4.2a: mirrors `Modal.tsx`'s own `FOCUSABLE_SELECTORS` — the
// active cell's enclosing `<td>` unconditionally carries `tabIndex={0}` during edit mode
// (`DataGrid` has no edit-mode concept of its own), so the browser's NATIVE Tab/Shift+Tab
// traversal from inside the editor would resolve back onto that same `<td>` rather than leaving
// the grid. This selector is used to find the real next/previous focusable element in the
// document, outside the grid, that a native Tab press would otherwise have to skip past.
export const FOCUSABLE_SELECTOR =
  'button:not([disabled]), input:not([disabled]), [href], select:not([disabled]), textarea:not([disabled]), [tabindex]:not([tabindex="-1"])';

/** Programmatically resolves and focuses the next (`"forward"`) or previous (`"backward"`)
 *  focusable element in the document that lies OUTSIDE `container`, in document order — the
 *  `.focus()` this file's Tab/Shift+Tab handler performs instead of relying on the browser's
 *  default traversal (design.md Decision 0). Falls back to the browser's default tab order
 *  (`tasks.md` 4.3b) when there is no such element (e.g. Tab from the grid's last focusable page
 *  element) by simply doing nothing — the browser's own default Tab handling still runs since
 *  this function's caller only calls `preventDefault()` once a target is actually found. */
export function focusOutsideGrid(
  container: HTMLElement,
  direction: "forward" | "backward",
): boolean {
  const all = Array.from(document.querySelectorAll<HTMLElement>(FOCUSABLE_SELECTOR));
  const outside = all.filter((el) => !container.contains(el));
  if (direction === "forward") {
    const target = outside.find(
      (el) => (container.compareDocumentPosition(el) & Node.DOCUMENT_POSITION_FOLLOWING) !== 0,
    );
    if (!target) return false;
    target.focus();
    return true;
  }
  const candidates = outside.filter(
    (el) => (container.compareDocumentPosition(el) & Node.DOCUMENT_POSITION_PRECEDING) !== 0,
  );
  const target = candidates[candidates.length - 1];
  if (!target) return false;
  target.focus();
  return true;
}
