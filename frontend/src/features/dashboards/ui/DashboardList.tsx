import { LayoutDashboard, Plus, SearchX } from "lucide-react";

import "./DashboardList.css";
import { useAppDispatch } from "../../../hooks/reduxHooks";
import type { Dashboard } from "../types/dashboard";
import { InlineError } from "../../../shared/chrome/InlineError";
import { SidebarRowsSkeleton } from "../../../shared/chrome/SidebarRowsSkeleton";
import { StatusMessage } from "../../../shared/chrome/StatusMessage";
import { EmptyState } from "../../../shared/ui/EmptyState";
import { ICON_SIZE } from "../../../shared/ui/iconSize";
import { dashboardAccessRole } from "../state/dashboardAccess";
import { escapeAttributeSelectorValue } from "./DashboardListHelpers";
import { useDashboardListState } from "./useDashboardListState";
import { useDashboardListFilter, useDashboardListFolders } from "./useDashboardListView";
import { DashboardListRow } from "./DashboardListRow";
import { DashboardFolderGroup } from "./DashboardFolderGroup";
import { FolderCreateForm } from "../../../shared/folders/FolderCreateForm";
import { UnfiledGroup } from "../../../shared/folders/FolderGroup";
import { useFolderDrag } from "../../../shared/folders/useFolderDrag";
import {
  DashboardCreateForm,
  DashboardListFilter,
  DashboardListHeader,
} from "./DashboardListSections";

export function DashboardList() {
  const dispatch = useAppDispatch();
  const {
    items,
    selectedDashboardId,
    status,
    error,
    folders,
    foldersError,
    isCreateMode,
    setIsCreateMode,
    isFolderCreateMode,
    setIsFolderCreateMode,
    folderName,
    setFolderName,
    folderCreateError,
    setFolderCreateError,
    movingId,
    setMovingId,
    name,
    setName,
    isSaving,
    createError,
    setCreateError,
    confirmDeleteId,
    setConfirmDeleteId,
    editingId,
    editingName,
    setEditingName,
    editingError,
    setEditingError,
    renameStatus,
    actionError,
    setActionError,
    filterQuery,
    setFilterQuery,
    buildOwn,
    currentUserId,
    shareDialog,
    handleCreateFolder,
    handleMove,
    isDuplicatePending,
    guardedDuplicateRun,
    handleCreateDashboard,
    startEditing,
    commitRename,
    handleRenameKeyDown,
    handleDeleteDashboard,
    handleDuplicateDashboard,
    handleExportDashboard,
    handleImportFile,
    assignments,
  } = useDashboardListState(dispatch);

  const { normalizedQuery, visibleItems, stagger, listRef } = useDashboardListFilter({
    items,
    selectedDashboardId,
    filterQuery,
  });
  let rowIndex = 0;

  const { folderOf, revealedFolderIds, endReveal, folderGroups, unfiledItems, unfiledTotal } =
    useDashboardListFolders({
      items,
      folders,
      assignments,
      selectedDashboardId,
      visibleItems,
      normalizedQuery,
    });

  // HEL-2035: drag a row onto a folder (or Unfiled) to move it; "Move to…" stays the keyboard and phone path.
  const drag = useFolderDrag((dashboardId, folderId) => void handleMove(dashboardId, folderId));

  function renderRow(dashboard: Dashboard) {
    const matchesQuery = dashboard.name.toLowerCase().includes(normalizedQuery);
    const isActive = dashboard.id === selectedDashboardId;
    const isOutsideFilter = !matchesQuery && isActive && normalizedQuery.length > 0;
    const itemClassName = isOutsideFilter
      ? "dashboard-list__item dashboard-list__item--outside-filter"
      : "dashboard-list__item";

    const isConfirmingDelete = confirmDeleteId === dashboard.id;
    // HEL-1773: a dashboard shared with the user carries a "Shared" marker, and its menu offers only what the role permits:
    // an editor renames and exports (the server allows both), a viewer gets no menu; share, duplicate, move and delete are
    // owner-only.
    const role = dashboardAccessRole(dashboard, currentUserId);
    const isShared = role !== "owner";
    const menuItems = [
      ...(role !== "viewer"
        ? [{ label: "Rename", onClick: () => startEditing(dashboard.id, dashboard.name) }]
        : []),
      ...(role === "owner"
        ? [
            {
              label: "Duplicate",
              onClick: () =>
                guardedDuplicateRun(dashboard.id, () => handleDuplicateDashboard(dashboard.id)),
              disabled: isDuplicatePending(dashboard.id),
            },
            {
              label: "Share",
              onClick: () =>
                shareDialog.open({
                  dashboardId: dashboard.id,
                  dashboardName: dashboard.name,
                  restoreFocusSelector: `button[aria-label="${escapeAttributeSelectorValue(`${dashboard.name} actions`)}"]`,
                }),
            },
          ]
        : []),
      ...(role !== "viewer"
        ? [
            {
              label: "Export",
              onClick: () => void handleExportDashboard(dashboard.id, dashboard.name),
            },
          ]
        : []),
      ...(role === "owner" && folders.length > 0
        ? [
            {
              label: "Move to…",
              onClick: () => {
                setConfirmDeleteId(null);
                setMovingId(dashboard.id);
              },
            },
          ]
        : []),
      ...(role === "owner"
        ? [
            {
              label: "Delete",
              onClick: () => setConfirmDeleteId(dashboard.id),
              danger: true,
            },
          ]
        : []),
    ];
    const entrance = stagger.itemProps(rowIndex++);
    return (
      <DashboardListRow
        key={dashboard.id}
        dashboard={dashboard}
        itemClassName={itemClassName}
        entrance={entrance}
        editingId={editingId}
        editingName={editingName}
        renameStatus={renameStatus}
        setEditingName={setEditingName}
        setEditingError={setEditingError}
        handleRenameKeyDown={handleRenameKeyDown}
        commitRename={commitRename}
        isShared={isShared}
        selectedDashboardId={selectedDashboardId}
        dispatch={dispatch}
        setConfirmDeleteId={setConfirmDeleteId}
        isOutsideFilter={isOutsideFilter}
        editingError={editingError}
        isConfirmingDelete={isConfirmingDelete}
        menuItems={menuItems}
        handleDeleteDashboard={handleDeleteDashboard}
        setActionError={setActionError}
        movingId={movingId}
        folders={folders}
        folderOf={folderOf}
        handleMove={handleMove}
        setMovingId={setMovingId}
        actionError={actionError}
        dragProps={
          role === "owner" && folders.length > 0 ? drag.itemProps(dashboard.id) : undefined
        }
      />
    );
  }

  return (
    <section className="dashboard-list" aria-label="dashboards" ref={listRef} data-move-scope="">
      <DashboardListHeader
        isFolderCreateMode={isFolderCreateMode}
        setIsFolderCreateMode={setIsFolderCreateMode}
        setFolderCreateError={setFolderCreateError}
        isCreateMode={isCreateMode}
        setIsCreateMode={setIsCreateMode}
        setCreateError={setCreateError}
      />
      <DashboardListFilter filterQuery={filterQuery} setFilterQuery={setFilterQuery} />
      {isFolderCreateMode ? (
        <FolderCreateForm
          inputId="dashboard-folder-name"
          onSubmit={handleCreateFolder}
          name={folderName}
          setName={setFolderName}
          error={folderCreateError}
        />
      ) : null}
      {foldersError !== null ? <InlineError error={foldersError} /> : null}
      {isCreateMode ? (
        <DashboardCreateForm
          handleCreateDashboard={handleCreateDashboard}
          name={name}
          setName={setName}
          isSaving={isSaving}
          handleImportFile={handleImportFile}
          createError={createError}
        />
      ) : null}
      {
        // HEL-528 design.md D3/D4/D11 — initial-load skeleton takes the same
        // (idle-or-loading, no items) gate the sidebar's other sections use, so
        // the pre-dispatch idle frame (`App.tsx` dispatches `fetchDashboards()`
        // unconditionally, but its mount effect runs after paint) renders the
        // skeleton rather than this list's own "No dashboards yet" empty state
        // one frame early. A refetch with dashboards already loaded keeps
        // rendering them instead of flashing back to placeholders.
        (status === "idle" || status === "loading") && items.length === 0 ? (
          <SidebarRowsSkeleton ariaLabel="Loading dashboards…" />
        ) : status === "failed" ? (
          <StatusMessage status="failed" message={error ?? undefined} />
        ) : visibleItems.length === 0 && !isCreateMode ? (
          normalizedQuery.length > 0 ? (
            // HEL-548 D3/6.1 — filter-to-zero is its own state: distinct
            // title/icon from "No dashboards yet" below, names the query,
            // offers only a way to clear it (never the create action, which
            // does not resolve a query that matched nothing).
            <EmptyState
              variant="sidebar"
              icon={<SearchX />}
              title="No matches"
              description={`No dashboards match "${filterQuery.trim()}".`}
              cta={{
                label: "Clear filter",
                onClick: () => setFilterQuery(""),
              }}
            />
          ) : (
            <EmptyState
              variant="sidebar"
              icon={<LayoutDashboard />}
              title="No dashboards yet"
              description="Create your first dashboard to start visualizing data."
              cta={{
                label: "New dashboard",
                icon: <Plus />,
                onClick: () => {
                  setIsCreateMode(true);
                  setCreateError(null);
                },
              }}
            />
          )
        ) : (
          <div className="dashboard-list__groups">
            {folders.length === 0 ? (
              <ul className="dashboard-list__items">{unfiledItems.map(renderRow)}</ul>
            ) : (
              <>
                {folderGroups.map(({ folder, dashboards, total }) => (
                  <DashboardFolderGroup
                    key={folder.id}
                    folder={folder}
                    count={total}
                    expanded={!folder.collapsed || revealedFolderIds.has(folder.id)}
                    onToggle={() => endReveal(folder.id)}
                    dropProps={drag.targetProps(folder.id)}
                    isDropTarget={drag.isOver(folder.id)}
                  >
                    <ul className="dashboard-list__items">{dashboards.map(renderRow)}</ul>
                  </DashboardFolderGroup>
                ))}
                {(unfiledItems.length > 0 || drag.dragging) && (
                  <UnfiledGroup
                    count={unfiledTotal}
                    dropProps={drag.targetProps(null)}
                    isDropTarget={drag.isOver(null)}
                  >
                    <ul className="dashboard-list__items">{unfiledItems.map(renderRow)}</ul>
                  </UnfiledGroup>
                )}
              </>
            )}
          </div>
        )
      }
      {buildOwn !== null && normalizedQuery.length === 0 ? (
        <ul className="dashboard-list__items dashboard-list__footer">
          <li className="dashboard-list__item">
            <button
              type="button"
              className="dashboard-list__button dashboard-list__build-own"
              onClick={buildOwn.run}
            >
              <Plus size={ICON_SIZE.sm} aria-hidden="true" />
              <span className="dashboard-list__name">{buildOwn.label}</span>
            </button>
          </li>
        </ul>
      ) : null}
    </section>
  );
}
