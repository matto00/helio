import type { Dispatch, HTMLAttributes, KeyboardEvent, SetStateAction } from "react";

import {
  isBackgroundTabClick,
  openInBackgroundTab,
  suppressMiddleMouseDown,
} from "../tabs/ui/backgroundTabClick";
import { setSelectedDashboardId } from "../state/dashboardsSlice";
import type { Dashboard } from "../types/dashboard";
import type { DashboardFolder } from "../types/dashboardFolder";
import { MovePicker } from "../../../shared/folders/MovePicker";
import { ActionsMenu, type ActionsMenuItem } from "../../../shared/chrome/ActionsMenu";
import { InlineError } from "../../../shared/chrome/InlineError";
import type { StaggeredItemProps } from "../../../shared/motion/useStaggeredEntrance";
import type { AppDispatch } from "../../../store/store";

// One dashboard row of `DashboardList`, extracted verbatim as a presentational component: it owns no state and
// calls no hooks; every value is the list's own, passed under the same name.
interface DashboardListRowProps {
  dashboard: Dashboard;
  itemClassName: string;
  entrance: StaggeredItemProps;
  editingId: string | null;
  editingName: string;
  renameStatus: "idle" | "saving";
  setEditingName: Dispatch<SetStateAction<string>>;
  setEditingError: Dispatch<SetStateAction<string | null>>;
  handleRenameKeyDown: (event: KeyboardEvent<HTMLInputElement>, dashboardId: string) => void;
  commitRename: (dashboardId: string) => Promise<void>;
  isShared: boolean;
  selectedDashboardId: string | null;
  dispatch: AppDispatch;
  setConfirmDeleteId: Dispatch<SetStateAction<string | null>>;
  isOutsideFilter: boolean;
  editingError: string | null;
  isConfirmingDelete: boolean;
  menuItems: ActionsMenuItem[];
  handleDeleteDashboard: (dashboardId: string) => Promise<void>;
  setActionError: Dispatch<SetStateAction<{ dashboardId: string; message: string } | null>>;
  movingId: string | null;
  folders: DashboardFolder[];
  folderOf: (dashboardId: string) => string | null;
  handleMove: (dashboardId: string, folderId: string | null) => Promise<void>;
  setMovingId: Dispatch<SetStateAction<string | null>>;
  actionError: { dashboardId: string; message: string } | null;
  /** Drag-to-move wiring (`useFolderDrag().itemProps`); set only on rows the caller may move. */
  dragProps?: HTMLAttributes<HTMLElement>;
}

export function DashboardListRow({
  dashboard,
  itemClassName,
  entrance,
  editingId,
  editingName,
  renameStatus,
  setEditingName,
  setEditingError,
  handleRenameKeyDown,
  commitRename,
  isShared,
  selectedDashboardId,
  dispatch,
  setConfirmDeleteId,
  isOutsideFilter,
  editingError,
  isConfirmingDelete,
  menuItems,
  handleDeleteDashboard,
  setActionError,
  movingId,
  folders,
  folderOf,
  handleMove,
  setMovingId,
  actionError,
  dragProps,
}: DashboardListRowProps) {
  return (
    <li
      {...dragProps}
      className={`${itemClassName} dashboard-list__item--row ${entrance.className}`}
      style={entrance.style}
      data-motion-key={dashboard.id}
    >
      <div className="dashboard-list__item-row">
        {editingId === dashboard.id ? (
          <div className="dashboard-list__rename">
            <input
              className="dashboard-list__rename-input"
              type="text"
              value={editingName}
              autoFocus
              disabled={renameStatus === "saving"}
              aria-label="Dashboard name"
              onChange={(e) => {
                setEditingName(e.target.value);
                setEditingError(null);
              }}
              onKeyDown={(e) => handleRenameKeyDown(e, dashboard.id)}
              onBlur={() => {
                // Disabling the input while a save is in flight blurs it
                // (a disabled element can't hold focus) — that's not a
                // user-initiated blur, so it must not double-commit.
                if (renameStatus === "saving") return;
                void commitRename(dashboard.id);
              }}
            />
            <InlineError error={editingError} />
          </div>
        ) : (
          <button
            type="button"
            className="dashboard-list__button"
            aria-label={isShared ? `${dashboard.name} (Shared)` : dashboard.name}
            aria-pressed={selectedDashboardId === dashboard.id}
            onMouseDown={suppressMiddleMouseDown}
            onAuxClick={(event) => {
              if (isBackgroundTabClick(event)) openInBackgroundTab(dispatch, dashboard.id);
            }}
            onClick={(event) => {
              setConfirmDeleteId(null);
              if (isBackgroundTabClick(event)) {
                openInBackgroundTab(dispatch, dashboard.id);
                return;
              }
              dispatch(setSelectedDashboardId(dashboard.id));
            }}
          >
            <span className="dashboard-list__name-group">
              <span className="dashboard-list__name">{dashboard.name}</span>
              {isShared && (
                <span className="dashboard-list__shared-badge" aria-hidden="true">
                  Shared
                </span>
              )}
              {isOutsideFilter && (
                <span className="dashboard-list__pinned-badge" aria-hidden="true">
                  active
                </span>
              )}
            </span>
            {selectedDashboardId === dashboard.id && (
              <span className="dashboard-list__active-dot" aria-label="Active dashboard" />
            )}
          </button>
        )}
        {editingId !== dashboard.id && !isConfirmingDelete && menuItems.length > 0 ? (
          <ActionsMenu
            label={`${dashboard.name} actions`}
            items={menuItems}
            triggerAttributes={{ "data-move-opener": dashboard.id }}
          />
        ) : null}
      </div>
      {isConfirmingDelete ? (
        <div className="dashboard-list__delete-confirm-row">
          <div className="dashboard-list__delete-confirm-actions">
            <button
              type="button"
              className="dashboard-list__delete-confirm-btn"
              onClick={() => void handleDeleteDashboard(dashboard.id)}
            >
              Confirm
            </button>
            <button
              type="button"
              className="dashboard-list__delete-cancel-btn"
              onClick={() => {
                setConfirmDeleteId(null);
                setActionError(null);
              }}
            >
              Cancel
            </button>
          </div>
        </div>
      ) : null}
      {movingId === dashboard.id ? (
        <MovePicker
          folders={folders}
          currentFolderId={folderOf(dashboard.id)}
          itemId={dashboard.id}
          itemName={dashboard.name}
          label={`Move ${dashboard.name} to folder`}
          onPick={(folderId) => handleMove(dashboard.id, folderId)}
          onCancel={() => setMovingId(null)}
        />
      ) : null}
      {actionError?.dashboardId === dashboard.id ? (
        <InlineError error={actionError.message} />
      ) : null}
    </li>
  );
}
