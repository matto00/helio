// Focus after the shared MovePicker closes (HEL-2079). A move re-renders the item's row inside another folder group, so
// the control the user was on is a different node afterwards. Nothing here keeps a node reference: controls are found
// again by marker and item id inside one scope, the list or table the picker belongs to.
//
//   data-move-scope   the list root (tables are scoped by their enclosing <table>)
//   data-move-opener  the item's "Move to" control, valued with the item id
//   data-move-folder  a folder header's toggle, valued with the folder id

const MAX_FRAMES = 10;

/** The list or table a picker belongs to, or null when `from` is in neither. */
export function scopeOf(from: Element): HTMLElement | null {
  return from.closest<HTMLElement>("[data-move-scope]") ?? from.closest<HTMLElement>("table");
}

export function findOpener(scope: Element, itemId: string): HTMLElement | null {
  return scope.querySelector<HTMLElement>(`[data-move-opener="${CSS.escape(itemId)}"]`);
}

/** The header toggle of a folder; `null` (Unfiled) has none because Unfiled cannot collapse. */
export function findFolderToggle(scope: Element, folderId: string | null): HTMLElement | null {
  if (folderId === null) return null;
  return scope.querySelector<HTMLElement>(`[data-move-folder="${CSS.escape(folderId)}"]`);
}

/** Last resort: the scope itself, made programmatically focusable so focus is at least inside the list. */
function focusRoot(scope: HTMLElement) {
  if (!scope.hasAttribute("tabindex")) scope.setAttribute("tabindex", "-1");
  scope.focus();
}

/** Cancel and Escape: back to the opener, else the list root. */
export function focusOpenerOrRoot(scope: HTMLElement, itemId: string) {
  const opener = findOpener(scope, itemId);
  if (opener) opener.focus();
  else focusRoot(scope);
}

/** The opener of the moved item wherever it is now, else the destination folder's header toggle. */
function resolveAfterMove(scope: HTMLElement, itemId: string, folderId: string | null) {
  return findOpener(scope, itemId) ?? findFolderToggle(scope, folderId);
}

/** After a pick: put focus on the moved item's opener in its new place, else the destination header, else the list
 *  root. The move is optimistic and re-renders over a frame or two, so this retries on animation frames while nothing
 *  better than the root is found. `settled` resolves when the move finished (it resolves on failure too, after the
 *  rollback): the chain then runs once more, but only when focus is still on what this call placed or on `body`, so a
 *  user who moved on is never pulled back. Depends on no component state, so it survives the picker's unmount. */
export function focusAfterPick(
  scope: HTMLElement,
  itemId: string,
  folderId: string | null,
  settled: Promise<void> | void,
) {
  let placed: HTMLElement | null = null;
  const place = (target: HTMLElement) => {
    placed = target;
    target.focus();
  };
  const frame = (remaining: number) => {
    if (!scope.isConnected) return;
    const target = resolveAfterMove(scope, itemId, folderId);
    if (target) place(target);
    else if (remaining > 0) requestAnimationFrame(() => frame(remaining - 1));
    else {
      focusRoot(scope);
      placed = scope;
    }
  };
  requestAnimationFrame(() => frame(MAX_FRAMES));
  if (!settled) return;
  // One frame after it settles, so the rollback of a failed move has been rendered before the chain runs again.
  void settled.then(() =>
    requestAnimationFrame(() => {
      if (!scope.isConnected) return;
      const active = document.activeElement;
      const ownsFocus = active === document.body || active === null || active === placed;
      if (!ownsFocus) return;
      const target = resolveAfterMove(scope, itemId, folderId);
      if (target) place(target);
    }),
  );
}
