import { useCallback, useEffect, useMemo, useState } from "react";

import { useIsPhoneShell } from "../../app/shell/useIsPhoneShell";
import {
  fetchDashboardFolders,
  setDashboardFolderCollapsed,
} from "../../features/dashboards/state/dashboardFoldersSlice";
import {
  fetchResourceFolders,
  setResourceFolderCollapsed,
} from "../../features/folders/state/resourceFoldersSlice";
import type { ResourceKind } from "../../features/folders/types/resourceFolder";
import { useAppDispatch, useAppSelector } from "../../hooks/reduxHooks";
import type { MobileNavSheetFolderModel } from "./mobileNavSheetTypes";
import type { PickerId } from "./sections";
import type { PickerSelectionItem } from "./usePickerSelection";

const SAVE_FAILED = "Failed to save folder state.";

function resourceKindOf(pickerId: PickerId): ResourceKind | null {
  if (pickerId === "sources") return "source";
  if (pickerId === "pipelines") return "pipeline";
  return null;
}

/** The folders the phone sheet groups its items by (HEL-2078). Folder data is requested only at phone width and only
 *  for the current section's kind (dashboards, sources or pipelines), so desktop routes make no extra request. The model
 *  is built from the caller's own folders and filings only: a pipeline shared with the caller that only its owner filed
 *  is unfiled, and a filing to a folder that no longer exists counts as unfiled (as in the side lists). `undefined` when
 *  not at phone width, for a section with no folders, or while the caller has none, so the sheet lists items flat. */
export function usePickerFolders(
  pickerId: PickerId,
  items: PickerSelectionItem[],
): MobileNavSheetFolderModel | undefined {
  const dispatch = useAppDispatch();
  const phone = useIsPhoneShell();
  const isDashboards = pickerId === "dashboards";
  const resourceKind = resourceKindOf(pickerId);
  const dashboardState = useAppSelector((root) => root.dashboardFolders);
  const resourceState = useAppSelector((root) =>
    resourceKind === null ? null : root.resourceFolders[resourceKind],
  );
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    if (!phone) return;
    if (isDashboards) void dispatch(fetchDashboardFolders());
    else if (resourceKind !== null) void dispatch(fetchResourceFolders(resourceKind));
  }, [dispatch, phone, isDashboards, resourceKind]);

  const onToggle = useCallback(
    (folderId: string, collapsed: boolean) => {
      setError(null);
      let saving: Promise<unknown>;
      if (isDashboards) {
        saving = dispatch(setDashboardFolderCollapsed({ folderId, collapsed })).unwrap();
      } else if (resourceKind !== null) {
        saving = dispatch(setResourceFolderCollapsed(resourceKind, folderId, collapsed));
      } else {
        return;
      }
      saving.catch((message: unknown) =>
        setError(typeof message === "string" ? message : SAVE_FAILED),
      );
    },
    [dispatch, isDashboards, resourceKind],
  );

  const source = isDashboards ? dashboardState : resourceState;
  return useMemo(() => {
    if (!phone || source === null || source.folders.length === 0) return undefined;
    const folderIds = new Set(source.folders.map((folder) => folder.id));
    const folderOf = (itemId: string): string | null => {
      const folderId = source.assignments[itemId];
      return folderId !== undefined && folderIds.has(folderId) ? folderId : null;
    };
    const active = items.find((item) => item.isActive);
    return {
      folders: source.folders.map((folder) => ({
        id: folder.id,
        name: folder.name,
        collapsed: folder.collapsed,
        itemIds: items.filter((item) => folderOf(item.id) === folder.id).map((item) => item.id),
      })),
      unfiledItemIds: items.filter((item) => folderOf(item.id) === null).map((item) => item.id),
      activeFolderId: active === undefined ? null : folderOf(active.id),
      onToggle,
      error,
    };
  }, [phone, source, items, onToggle, error]);
}
