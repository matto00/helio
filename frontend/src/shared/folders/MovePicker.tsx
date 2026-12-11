export interface FolderOption {
  id: string;
  name: string;
}

interface MovePickerProps {
  folders: FolderOption[];
  /** The folder the item is in now, or null when unfiled. */
  currentFolderId: string | null;
  onPick: (folderId: string | null) => void;
  onCancel: () => void;
  /** Accessible name of the group, e.g. "Move Sales to folder"; defaults to "Move to". */
  label?: string;
}

/** "Move to..." for one item: every folder plus Unfiled, as plain buttons under the row so it is operable by keyboard.
 *  The current location is marked and disabled. */
export function MovePicker({
  folders,
  currentFolderId,
  onPick,
  onCancel,
  label = "Move to",
}: MovePickerProps) {
  const targets: { id: string | null; label: string }[] = [
    ...folders.map((folder) => ({ id: folder.id, label: folder.name })),
    { id: null, label: "Unfiled" },
  ];
  return (
    <div className="dashboard-list__move" role="group" aria-label={label}>
      <span className="dashboard-list__move-title">Move to</span>
      {targets.map((target) => (
        <button
          key={target.id ?? "unfiled"}
          type="button"
          className="dashboard-list__move-option"
          aria-pressed={target.id === currentFolderId}
          disabled={target.id === currentFolderId}
          onClick={() => onPick(target.id)}
        >
          {target.label}
        </button>
      ))}
      <button type="button" className="dashboard-list__delete-cancel-btn" onClick={onCancel}>
        Cancel
      </button>
    </div>
  );
}
