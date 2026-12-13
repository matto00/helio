import type { HTMLAttributes, ReactNode } from "react";

import { useAppDispatch } from "../../../hooks/reduxHooks";
import { FolderGroup } from "../../../shared/folders/FolderGroup";
import {
  deleteDashboardFolder,
  renameDashboardFolder,
  setDashboardFolderCollapsed,
} from "../state/dashboardFoldersSlice";
import type { DashboardFolder } from "../types/dashboardFolder";

interface DashboardFolderGroupProps {
  folder: DashboardFolder;
  /** Dashboards in the folder (not narrowed by the filter). */
  count: number;
  /** What is shown: the saved state, or a one-time reveal after navigating into a collapsed folder. */
  expanded: boolean;
  /** Called when the disclosure is used, so a one-time reveal ends and the shown state matches what is saved. */
  onToggle: () => void;
  /** Drag-to-move wiring from the list's `useFolderDrag` (this group is a drop target). */
  dropProps?: HTMLAttributes<HTMLElement>;
  isDropTarget?: boolean;
  children: ReactNode;
}

/** One folder in the dashboards context list: the shared folder group wired to the dashboard folders slice.
 *  Collapsing is saved on the server (optimistic, rolled back on failure). */
export function DashboardFolderGroup({
  folder,
  count,
  expanded,
  onToggle,
  dropProps,
  isDropTarget,
  children,
}: DashboardFolderGroupProps) {
  const dispatch = useAppDispatch();
  return (
    <FolderGroup
      dropProps={dropProps}
      isDropTarget={isDropTarget}
      name={folder.name}
      moveFolderId={folder.id}
      count={count}
      expanded={expanded}
      itemNoun="dashboards"
      onToggle={(collapsed) => {
        onToggle();
        void dispatch(setDashboardFolderCollapsed({ folderId: folder.id, collapsed }));
      }}
      onRename={async (name) => {
        await dispatch(renameDashboardFolder({ folderId: folder.id, name })).unwrap();
      }}
      onDelete={async () => {
        await dispatch(deleteDashboardFolder({ folderId: folder.id })).unwrap();
      }}
    >
      {children}
    </FolderGroup>
  );
}
