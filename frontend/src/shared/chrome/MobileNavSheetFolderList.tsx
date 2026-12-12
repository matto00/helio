import { ChevronDown, ChevronRight } from "lucide-react";
import { useState } from "react";

import "./MobileNavSheetFolders.css";
import { InlineError } from "./InlineError";
import { MobileNavSheetFooterRow, MobileNavSheetRow } from "./MobileNavSheetRow";
import type {
  MobileNavSheetFolder,
  MobileNavSheetFolderModel,
  MobileNavSheetItem,
  MobileNavSheetProps,
} from "./mobileNavSheetTypes";
import { ICON_SIZE } from "../ui/iconSize";

interface MobileNavSheetFolderListProps {
  items: MobileNavSheetItem[];
  model: MobileNavSheetFolderModel;
  onSelect: (item: MobileNavSheetItem) => void;
  onClose: () => void;
  secondaryAction: MobileNavSheetProps["secondaryAction"];
  footerAction: MobileNavSheetProps["footerAction"];
}

/** The folder holding the active item when it is saved collapsed: the one folder revealed when the sheet opens. */
function foldersToReveal(model: MobileNavSheetFolderModel): ReadonlySet<string> {
  const folder = model.folders.find((f) => f.id === model.activeFolderId);
  return new Set(folder?.collapsed ? [folder.id] : []);
}

/** The sheet's items grouped by the caller's folders (HEL-2078): a disclosure per folder in creation order, then
 *  Unfiled. The sheet renders nothing while closed, so this mounts on every open and the reveal below starts fresh:
 *  the folder holding the active item is shown expanded for this open even when saved collapsed, without writing it.
 *  A tap flips what is shown and saves the new state through the model, and the sheet stays open. */
export function MobileNavSheetFolderList({
  items,
  model,
  onSelect,
  onClose,
  secondaryAction,
  footerAction,
}: MobileNavSheetFolderListProps) {
  const [revealedFolderIds, setRevealedFolderIds] = useState(() => foldersToReveal(model));
  // The active folder can change or arrive after the sheet opened: React's adjust-state-while-rendering pattern.
  const [seenActiveFolderId, setSeenActiveFolderId] = useState(model.activeFolderId);
  if (seenActiveFolderId !== model.activeFolderId) {
    setSeenActiveFolderId(model.activeFolderId);
    const reveal = foldersToReveal(model);
    if (reveal.size > 0) setRevealedFolderIds((ids) => new Set([...ids, ...reveal]));
  }

  const byId = new Map(items.map((item) => [item.id, item]));
  const itemsOf = (ids: string[]) =>
    ids.flatMap((id) => {
      const item = byId.get(id);
      return item === undefined ? [] : [item];
    });
  const rows = (list: MobileNavSheetItem[]) => (
    <ul className="mobile-nav-sheet__group-items">
      {list.map((item) => (
        <MobileNavSheetRow
          key={item.id}
          item={item}
          secondaryAction={secondaryAction}
          onSelect={onSelect}
          onClose={onClose}
        />
      ))}
    </ul>
  );

  function toggle(folder: MobileNavSheetFolder, shown: boolean) {
    setRevealedFolderIds((ids) => {
      const next = new Set(ids);
      next.delete(folder.id);
      return next;
    });
    // What was shown flips: an expanded folder is saved collapsed, a collapsed one saved expanded.
    model.onToggle(folder.id, shown);
  }

  const unfiled = itemsOf(model.unfiledItemIds);

  return (
    <div className="mobile-nav-sheet__list mobile-nav-sheet__list--grouped">
      {model.folders.map((folder) => {
        const shown = !folder.collapsed || revealedFolderIds.has(folder.id);
        const Chevron = shown ? ChevronDown : ChevronRight;
        const inFolder = itemsOf(folder.itemIds);
        return (
          <section
            key={folder.id}
            className="mobile-nav-sheet__folder"
            aria-label={`Folder ${folder.name}`}
          >
            <button
              type="button"
              className="mobile-nav-sheet__folder-toggle"
              aria-expanded={shown}
              onClick={() => toggle(folder, shown)}
            >
              <Chevron size={ICON_SIZE.sm} aria-hidden="true" />
              <span className="mobile-nav-sheet__folder-name">{folder.name}</span>
              <span className="mobile-nav-sheet__folder-count">{inFolder.length}</span>
            </button>
            {shown && rows(inFolder)}
          </section>
        );
      })}
      {unfiled.length > 0 && (
        <section className="mobile-nav-sheet__folder" aria-label="Unfiled">
          <h3 className="mobile-nav-sheet__folder-title">
            <span className="mobile-nav-sheet__folder-name">Unfiled</span>
            <span className="mobile-nav-sheet__folder-count">{unfiled.length}</span>
          </h3>
          {rows(unfiled)}
        </section>
      )}
      <InlineError error={model.error} />
      {footerAction != null && (
        <ul className="mobile-nav-sheet__group-items">
          <MobileNavSheetFooterRow footerAction={footerAction} onClose={onClose} />
        </ul>
      )}
    </div>
  );
}
