import { ChevronDown, ChevronRight } from "lucide-react";
import { useRef, useState, type HTMLAttributes, type KeyboardEvent } from "react";

import { ActionsMenu } from "../chrome/ActionsMenu";
import { InlineError } from "../chrome/InlineError";
import { ICON_SIZE } from "../ui/iconSize";

export interface FolderHeaderProps {
  name: string;
  /** Items in the folder (not narrowed by a filter). */
  count: number;
  /** What is shown: the saved state, or a one-time reveal after navigating into a collapsed folder. */
  expanded: boolean;
  /** The disclosure was used: `collapsed` is the new saved state. The caller ends any one-time reveal and saves it. */
  onToggle: (collapsed: boolean) => void;
  /** Rename the folder; rejects with the message to show on failure. */
  onRename: (name: string) => Promise<void>;
  /** Delete the folder (its items are kept and move to Unfiled); rejects with the message to show on failure. */
  onDelete: () => Promise<void>;
  /** Plural noun for the confirm warning, e.g. "dashboards". */
  itemNoun: string;
  /** Drag-and-drop target wiring from `useFolderDrag().targetProps(folderId)`. */
  dropProps?: HTMLAttributes<HTMLElement>;
  /** The folder's id, set as `data-move-folder` on the toggle so the Move to picker can focus it when a moved item
   *  lands in this folder collapsed (HEL-2079). It changes no name or visible state. */
  moveFolderId?: string;
}

function messageOf(err: unknown, fallback: string): string {
  return typeof err === "string" ? err : fallback;
}

/** A folder's header: a disclosure toggle (name + mono count), inline rename, delete with confirm. Rendered by
 *  `FolderGroup` in the lists and, spanning every column, by the overview tables. Collapsing is saved by the caller. */
export function FolderHeader({
  name,
  count,
  expanded,
  onToggle,
  onRename,
  onDelete,
  itemNoun,
  dropProps,
  moveFolderId,
}: FolderHeaderProps) {
  const [renaming, setRenaming] = useState(false);
  const [draftName, setDraftName] = useState(name);
  const [confirmingDelete, setConfirmingDelete] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const cancelled = useRef(false);

  function startRename() {
    cancelled.current = false;
    setDraftName(name);
    setError(null);
    setRenaming(true);
  }

  async function commitRename() {
    if (cancelled.current) return;
    const trimmed = draftName.trim();
    if (trimmed === name) {
      setRenaming(false);
      return;
    }
    if (trimmed.length === 0) {
      setError("Name must not be blank.");
      return;
    }
    try {
      await onRename(trimmed);
      setRenaming(false);
      setError(null);
    } catch (err) {
      setError(messageOf(err, "Failed to rename folder."));
    }
  }

  function onRenameKeyDown(event: KeyboardEvent<HTMLInputElement>) {
    if (event.key === "Enter") void commitRename();
    else if (event.key === "Escape") {
      cancelled.current = true;
      setRenaming(false);
      setError(null);
    }
  }

  async function confirmDelete() {
    try {
      await onDelete();
    } catch (err) {
      setError(messageOf(err, "Failed to delete folder."));
    }
  }

  const Chevron = expanded ? ChevronDown : ChevronRight;

  return (
    <>
      <div className="dashboard-list__folder-header" {...dropProps}>
        {renaming ? (
          <input
            className="dashboard-list__rename-input"
            type="text"
            value={draftName}
            autoFocus
            aria-label="Folder name"
            onChange={(event) => {
              setDraftName(event.target.value);
              setError(null);
            }}
            onKeyDown={onRenameKeyDown}
            onBlur={() => void commitRename()}
          />
        ) : (
          <button
            type="button"
            className="dashboard-list__folder-toggle"
            aria-expanded={expanded}
            data-move-folder={moveFolderId}
            onClick={() => onToggle(expanded)}
          >
            <Chevron size={ICON_SIZE.sm} aria-hidden="true" />
            <span className="dashboard-list__folder-name">{name}</span>
            <span className="dashboard-list__folder-count">{count}</span>
          </button>
        )}
        {!renaming && !confirmingDelete && (
          <ActionsMenu
            label={`${name} folder actions`}
            items={[
              { label: "Rename folder", onClick: startRename },
              { label: "Delete folder", onClick: () => setConfirmingDelete(true), danger: true },
            ]}
          />
        )}
      </div>
      {confirmingDelete && (
        <div className="dashboard-list__delete-confirm-row dashboard-list__folder-confirm">
          <p className="dashboard-list__folder-warning" role="alert">
            Its {itemNoun} are kept and move to Unfiled.
          </p>
          <div className="dashboard-list__delete-confirm-actions">
            <button
              type="button"
              className="dashboard-list__delete-confirm-btn"
              onClick={() => void confirmDelete()}
            >
              Confirm
            </button>
            <button
              type="button"
              className="dashboard-list__delete-cancel-btn"
              onClick={() => {
                setConfirmingDelete(false);
                setError(null);
              }}
            >
              Cancel
            </button>
          </div>
        </div>
      )}
      <InlineError error={error} />
    </>
  );
}
