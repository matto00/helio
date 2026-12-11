import { useState } from "react";

interface RevealableFolder {
  id: string;
  collapsed: boolean;
}

/** Navigating into an item filed in a folder saved as collapsed reveals that folder once. After that the disclosure
 *  always flips what is shown (and what it saves), so the folder holding the open item can still be closed. React's
 *  "adjust state while rendering" pattern: the reveal is keyed on (open item, its folder), so it fires on navigation and
 *  when the folder list first arrives, never on a later re-render. */
export function useFolderReveal({
  folders,
  activeItemId,
  activeFolderId,
}: {
  folders: readonly RevealableFolder[];
  activeItemId: string | null;
  activeFolderId: string | null;
}) {
  const revealKey = `${activeItemId ?? ""}:${activeFolderId ?? ""}`;
  const [seenRevealKey, setSeenRevealKey] = useState(revealKey);
  const [revealedFolderIds, setRevealedFolderIds] = useState<ReadonlySet<string>>(new Set());
  if (seenRevealKey !== revealKey) {
    setSeenRevealKey(revealKey);
    const folder = folders.find((f) => f.id === activeFolderId);
    if (folder?.collapsed) setRevealedFolderIds((ids) => new Set(ids).add(folder.id));
  }
  return {
    revealedFolderIds,
    isExpanded: (folder: RevealableFolder) => !folder.collapsed || revealedFolderIds.has(folder.id),
    endReveal: (folderId: string) =>
      setRevealedFolderIds((ids) => {
        const next = new Set(ids);
        next.delete(folderId);
        return next;
      }),
  };
}
