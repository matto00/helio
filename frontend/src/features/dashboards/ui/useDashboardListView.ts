import { useState } from "react";

import { useLayoutSlide } from "../../../shared/motion/useLayoutSlide";
import { useStaggeredEntrance } from "../../../shared/motion/useStaggeredEntrance";
import type { RootState } from "../../../store/store";
import type { Dashboard } from "../types/dashboard";

export function useDashboardListFilter({
  items,
  selectedDashboardId,
  filterQuery,
}: {
  items: Dashboard[];
  selectedDashboardId: string | null;
  filterQuery: string;
}) {
  // Active dashboard is always pinned first; matching non-active items follow; non-matches hidden.
  const normalizedQuery = filterQuery.toLowerCase().trim();
  const visibleItems = (() => {
    if (normalizedQuery.length === 0) return items;
    const active = items.find((d) => d.id === selectedDashboardId);
    const matches = items.filter(
      (d) => d.id !== selectedDashboardId && d.name.toLowerCase().includes(normalizedQuery),
    );
    return active ? [active, ...matches] : matches;
  })();

  // HEL-1574: folders are per-user and server-side. A filing whose folder no longer exists counts as unfiled.
  // HEL-1573: rows stagger in once when the list first shows them, and slide to their new place when a sibling is
  // added, removed or moves between folders.
  const stagger = useStaggeredEntrance(visibleItems.length);
  const listRef = useLayoutSlide<HTMLElement>();

  return { normalizedQuery, visibleItems, stagger, listRef };
}

export function useDashboardListFolders({
  items,
  folders,
  assignments,
  selectedDashboardId,
  visibleItems,
  normalizedQuery,
}: {
  items: Dashboard[];
  folders: RootState["dashboardFolders"]["folders"];
  assignments: RootState["dashboardFolders"]["assignments"];
  selectedDashboardId: string | null;
  visibleItems: Dashboard[];
  normalizedQuery: string;
}) {
  const folderIds = new Set(folders.map((folder) => folder.id));
  const folderOf = (dashboardId: string): string | null => {
    const folderId = assignments[dashboardId];
    return folderId !== undefined && folderIds.has(folderId) ? folderId : null;
  };
  // Navigating into a folder saved as collapsed reveals it once. After that the disclosure always flips what is shown
  // (and what it saves), so the folder holding the open dashboard can still be closed. React's "adjust state while
  // rendering" pattern: the reveal is keyed on (open dashboard, its folder), so it fires on navigation and when the
  // folder list first arrives, never on a later re-render.
  const activeFolderId = selectedDashboardId === null ? null : folderOf(selectedDashboardId);
  const revealKey = `${selectedDashboardId ?? ""}:${activeFolderId ?? ""}`;
  const [seenRevealKey, setSeenRevealKey] = useState(revealKey);
  const [revealedFolderIds, setRevealedFolderIds] = useState<ReadonlySet<string>>(new Set());
  if (seenRevealKey !== revealKey) {
    setSeenRevealKey(revealKey);
    const folder = folders.find((f) => f.id === activeFolderId);
    if (folder?.collapsed) setRevealedFolderIds((ids) => new Set(ids).add(folder.id));
  }
  const folderGroups = folders
    .map((folder) => ({
      folder,
      dashboards: visibleItems.filter((d) => folderOf(d.id) === folder.id),
      total: items.filter((d) => folderOf(d.id) === folder.id).length,
    }))
    // A filter hides the folders it leaves empty; unfiltered, an empty folder still shows.
    .filter((group) => normalizedQuery.length === 0 || group.dashboards.length > 0);
  const unfiledItems = visibleItems.filter((d) => folderOf(d.id) === null);
  const unfiledTotal = items.filter((d) => folderOf(d.id) === null).length;

  return {
    folderOf,
    revealedFolderIds,
    setRevealedFolderIds,
    folderGroups,
    unfiledItems,
    unfiledTotal,
  };
}
