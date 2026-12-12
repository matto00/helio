import { useLayoutEffect, useRef, type KeyboardEvent } from "react";

import { focusAfterPick, focusOpenerOrRoot, scopeOf } from "./moveFocus";

export interface FolderOption {
  id: string;
  name: string;
}

interface MovePickerProps {
  folders: FolderOption[];
  /** The folder the item is in now, or null when unfiled. */
  currentFolderId: string | null;
  /** The item being moved: after the move the picker finds its "Move to" opener again by this id (`data-move-opener`). */
  itemId: string;
  /** Returns the move's promise when it has one, so focus can be corrected once a failed move is rolled back. */
  onPick: (folderId: string | null) => void | Promise<void>;
  onCancel: () => void;
  /** Accessible name of the group, e.g. "Move Sales to folder"; defaults to "Move to". */
  label?: string;
}

/** "Move to..." for one item: every folder plus Unfiled, as plain buttons under the row so it is operable by keyboard.
 *  The current location is marked and disabled. It owns keyboard focus for its whole life (HEL-2079): it takes focus
 *  on open, Escape cancels it, and Cancel, Escape and a pick leave focus on a control (`moveFocus`), never the body. */
export function MovePicker({
  folders,
  currentFolderId,
  itemId,
  onPick,
  onCancel,
  label = "Move to",
}: MovePickerProps) {
  const groupRef = useRef<HTMLDivElement>(null);
  const targets: { id: string | null; label: string }[] = [
    ...folders.map((folder) => ({ id: folder.id, label: folder.name })),
    { id: null, label: "Unfiled" },
  ];

  useLayoutEffect(() => {
    const group = groupRef.current;
    const first = group?.querySelector<HTMLButtonElement>("button:not(:disabled)");
    first?.focus();
  }, []);

  function cancel() {
    const scope = groupRef.current ? scopeOf(groupRef.current) : null;
    onCancel();
    if (scope) focusOpenerOrRoot(scope, itemId);
  }

  function pick(folderId: string | null) {
    const scope = groupRef.current ? scopeOf(groupRef.current) : null;
    const settled = onPick(folderId);
    if (scope) focusAfterPick(scope, itemId, folderId, settled);
  }

  function onKeyDown(event: KeyboardEvent<HTMLDivElement>) {
    if (event.key !== "Escape") return;
    event.preventDefault();
    event.stopPropagation();
    cancel();
  }

  return (
    <div
      ref={groupRef}
      className="dashboard-list__move"
      role="group"
      aria-label={label}
      onKeyDown={onKeyDown}
    >
      <span className="dashboard-list__move-title">Move to</span>
      {targets.map((target) => (
        <button
          key={target.id ?? "unfiled"}
          type="button"
          className="dashboard-list__move-option"
          aria-pressed={target.id === currentFolderId}
          disabled={target.id === currentFolderId}
          onClick={() => pick(target.id)}
        >
          {target.label}
        </button>
      ))}
      <button type="button" className="dashboard-list__delete-cancel-btn" onClick={cancel}>
        Cancel
      </button>
    </div>
  );
}
