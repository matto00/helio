import { useEffect, useLayoutEffect, useRef, useState, type KeyboardEvent } from "react";

import { useIsPhoneShell } from "../../app/shell/useIsPhoneShell";
import { BottomSheet } from "../motion/BottomSheet";
import { focusAfterPick, focusOpenerOrRoot, scopeOf } from "./moveFocus";
import "./MovePicker.css";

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
  /** The item's display name: the phone sheet's title reads "Move <name> to" (HEL-2097). */
  itemName: string;
  /** Returns the move's promise when it has one, so focus can be corrected once a failed move is rolled back. */
  onPick: (folderId: string | null) => void | Promise<void>;
  onCancel: () => void;
  /** Accessible name of the group, e.g. "Move Sales to folder"; defaults to "Move to". */
  label?: string;
}

/** What closed the sheet, recorded by the first close request (a second one during the exit never replaces it). */
type Outcome = { kind: "cancel" } | { kind: "pick"; folderId: string | null };

/** "Move to..." for one item: every folder plus Unfiled, as plain buttons under the row so it is operable by keyboard.
 *  The current location is marked and disabled. It owns keyboard focus for its whole life (HEL-2079): it takes focus
 *  on open, Escape cancels it, and Cancel, Escape and a pick leave focus on a control (`moveFocus`), never the body.
 *
 *  At the phone shell width (HEL-2097) the same group is a bottom sheet titled "Move <item> to": the sheet sits in the
 *  top layer, not next to the control, so the title is what says which item is moving. The sheet keeps the dialog open
 *  through its exit animation; nothing that moves focus or unmounts the picker runs until the dialog has closed (the
 *  effect keyed on `sheetOpen`), so the HEL-2079 focus rules, not `Modal`'s restore, decide where focus ends up. */
export function MovePicker({
  folders,
  currentFolderId,
  itemId,
  itemName,
  onPick,
  onCancel,
  label = "Move to",
}: MovePickerProps) {
  const phone = useIsPhoneShell();
  const groupRef = useRef<HTMLDivElement>(null);
  const closeRef = useRef<(() => void) | null>(null);
  const outcomeRef = useRef<{ outcome: Outcome; scope: HTMLElement | null } | null>(null);
  const [sheetOpen, setSheetOpen] = useState(true);
  const targets: { id: string | null; label: string }[] = [
    ...folders.map((folder) => ({ id: folder.id, label: folder.name })),
    { id: null, label: "Unfiled" },
  ];

  function focusFirst() {
    const first = groupRef.current?.querySelector<HTMLButtonElement>("button:not(:disabled)");
    first?.focus();
  }

  function scope(): HTMLElement | null {
    return groupRef.current ? scopeOf(groupRef.current) : null;
  }

  // In place: a layout effect, before paint. Not usable for the sheet: it runs before `Modal`'s passive effect calls
  // `showModal()`, and a closed `<dialog>` is `display: none`, so `focus()` would be a no-op.
  useLayoutEffect(() => {
    if (!phone) focusFirst();
  }, [phone]);

  // Sheet: a passive effect of the sheet's parent runs after the child `Modal`'s, so after `showModal()`.
  useEffect(() => {
    if (phone) focusFirst();
  }, [phone]);

  /** Records the first outcome, with the scope found from the picker's own node while it is still mounted. */
  function record(outcome: Outcome): boolean {
    if (outcomeRef.current !== null) return false;
    outcomeRef.current = { outcome, scope: scope() };
    return true;
  }

  function runOutcome(outcome: Outcome, outcomeScope: HTMLElement | null) {
    if (outcome.kind === "cancel") {
      onCancel();
      if (outcomeScope) focusOpenerOrRoot(outcomeScope, itemId);
    } else {
      const settled = onPick(outcome.folderId);
      if (outcomeScope) focusAfterPick(outcomeScope, itemId, outcome.folderId, settled);
    }
  }

  // Sheet: the dialog is closed once `onClosed` has flipped `sheetOpen`. This passive effect runs after `Modal`'s own
  // (child effects first) `dialog.close()` and focus restore in the same commit, so the HEL-2079 target wins.
  useEffect(() => {
    if (!phone || sheetOpen) return;
    const recorded = outcomeRef.current ?? {
      outcome: { kind: "cancel" } as Outcome,
      scope: scope(),
    };
    runOutcome(recorded.outcome, recorded.scope);
    // Keyed on the close alone: `runOutcome` reads the props current at that moment.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [sheetOpen]);

  function cancel() {
    if (phone) closeRef.current?.();
    else runOutcome({ kind: "cancel" }, scope());
  }

  function pick(folderId: string | null) {
    if (!phone) {
      runOutcome({ kind: "pick", folderId }, scope());
      return;
    }
    // A second tap during the exit animation never replaces the recorded pick.
    if (record({ kind: "pick", folderId })) closeRef.current?.();
  }

  function onKeyDown(event: KeyboardEvent<HTMLDivElement>) {
    if (event.key !== "Escape") return;
    event.preventDefault();
    event.stopPropagation();
    cancel();
  }

  const group = (
    <div
      ref={groupRef}
      className={phone ? "dashboard-list__move move-picker__group--sheet" : "dashboard-list__move"}
      role="group"
      aria-label={label}
      onKeyDown={onKeyDown}
    >
      {!phone && <span className="dashboard-list__move-title">Move to</span>}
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

  if (!phone) return group;
  return (
    <BottomSheet
      open={sheetOpen}
      fit
      title={`Move ${itemName} to`}
      className="move-picker-sheet"
      closeRef={closeRef}
      onRequestClose={() => {
        record({ kind: "cancel" });
      }}
      onClosed={() => setSheetOpen(false)}
    >
      {group}
    </BottomSheet>
  );
}
