import type { ChangeEvent, Dispatch, FormEvent, ReactElement, SetStateAction } from "react";
import { FolderPlus, X } from "lucide-react";

import type { Dashboard } from "../types/dashboard";
import type { DashboardFolder } from "../types/dashboardFolder";
import { DashboardFolderGroup } from "./DashboardFolderGroup";
import { InlineError } from "../../../shared/chrome/InlineError";
import { IconButton } from "../../../shared/ui/IconButton";
import { ICON_SIZE } from "../../../shared/ui/iconSize";
import { TextField } from "../../../shared/ui/TextField";

// The static sections of `DashboardList`, extracted verbatim as presentational components: none owns state or
// calls a hook; every value is the list's own, passed under the same name.

export function DashboardListHeader({
  isFolderCreateMode,
  setIsFolderCreateMode,
  setFolderCreateError,
  isCreateMode,
  setIsCreateMode,
  setCreateError,
}: {
  isFolderCreateMode: boolean;
  setIsFolderCreateMode: Dispatch<SetStateAction<boolean>>;
  setFolderCreateError: Dispatch<SetStateAction<string | null>>;
  isCreateMode: boolean;
  setIsCreateMode: Dispatch<SetStateAction<boolean>>;
  setCreateError: Dispatch<SetStateAction<string | null>>;
}) {
  return (
    <header className="dashboard-list__header">
      <span />
      <div className="dashboard-list__header-actions">
        <IconButton
          icon={<FolderPlus size={ICON_SIZE.sm} />}
          variant="secondary"
          size="xs"
          aria-label={isFolderCreateMode ? "Cancel folder create" : "New folder"}
          onClick={() => {
            setIsFolderCreateMode((open) => !open);
            setFolderCreateError(null);
          }}
        />
        <IconButton
          icon="+"
          variant="secondary"
          size="xs"
          aria-label={isCreateMode ? "Cancel dashboard create" : "Add dashboard"}
          onClick={() => {
            setIsCreateMode((open) => !open);
            setCreateError(null);
          }}
        />
      </div>
    </header>
  );
}

export function DashboardListFilter({
  filterQuery,
  setFilterQuery,
}: {
  filterQuery: string;
  setFilterQuery: Dispatch<SetStateAction<string>>;
}) {
  return (
    <div className="dashboard-list__filter">
      <label className="dashboard-list__filter-label" htmlFor="dashboard-filter-input">
        Filter dashboards
      </label>
      <div className="dashboard-list__filter-wrapper">
        <TextField
          id="dashboard-filter-input"
          className="dashboard-list__filter-input"
          type="text"
          value={filterQuery}
          onChange={(event) => setFilterQuery(event.target.value)}
          placeholder="Search..."
          aria-label="Filter dashboards by name"
        />
        {filterQuery.length > 0 ? (
          <button
            type="button"
            className="dashboard-list__filter-clear"
            aria-label="Clear filter"
            title="Clear filter"
            onClick={() => setFilterQuery("")}
          >
            <X aria-hidden="true" />
          </button>
        ) : null}
      </div>
    </div>
  );
}

export function DashboardFolderCreateForm({
  handleCreateFolder,
  folderName,
  setFolderName,
  folderCreateError,
}: {
  handleCreateFolder: (event: FormEvent<HTMLFormElement>) => Promise<void>;
  folderName: string;
  setFolderName: Dispatch<SetStateAction<string>>;
  folderCreateError: string | null;
}) {
  return (
    <form className="dashboard-list__create" onSubmit={handleCreateFolder}>
      <label className="dashboard-list__create-label" htmlFor="dashboard-folder-name">
        Folder name
      </label>
      <TextField
        id="dashboard-folder-name"
        className="dashboard-list__create-input"
        type="text"
        value={folderName}
        onChange={(event) => setFolderName(event.target.value)}
        placeholder="Daily"
        aria-label="Folder name"
        autoFocus
      />
      <button
        type="submit"
        className="dashboard-list__create-submit"
        disabled={folderName.trim().length === 0}
      >
        Create folder
      </button>
      <InlineError error={folderCreateError} variant="banner" />
    </form>
  );
}

export function DashboardCreateForm({
  handleCreateDashboard,
  name,
  setName,
  isSaving,
  handleImportFile,
  createError,
}: {
  handleCreateDashboard: (event: FormEvent<HTMLFormElement>) => Promise<void>;
  name: string;
  setName: Dispatch<SetStateAction<string>>;
  isSaving: boolean;
  handleImportFile: (event: ChangeEvent<HTMLInputElement>) => Promise<void>;
  createError: string | null;
}) {
  return (
    <form className="dashboard-list__create" onSubmit={handleCreateDashboard}>
      <label className="dashboard-list__create-label" htmlFor="dashboard-create-name">
        Dashboard name
      </label>
      <TextField
        id="dashboard-create-name"
        className="dashboard-list__create-input"
        type="text"
        value={name}
        onChange={(event) => setName(event.target.value)}
        placeholder="Operations"
        aria-label="Dashboard name"
        autoFocus
      />
      <button
        type="submit"
        className="dashboard-list__create-submit"
        disabled={isSaving || name.trim().length === 0}
      >
        {isSaving ? "Creating..." : "Create dashboard"}
      </button>
      <input
        id="dashboard-import-file"
        className="dashboard-list__import-input"
        type="file"
        accept=".json"
        disabled={isSaving}
        onChange={handleImportFile}
        aria-label="Import dashboard from JSON file"
      />
      <label className="dashboard-list__import-label" htmlFor="dashboard-import-file">
        {isSaving ? "Importing..." : "Import from file"}
      </label>
      {/* HEL-548 D6a — "banner" (role="alert" + lucide error icon,
            InlineError.tsx:67-73) instead of the bare-text default, so this
            surface meets the bar `toast-emission-integrity` requires before
            the createDashboard.rejected toast can be removed (task 3.6). */}
      <InlineError error={createError} variant="banner" />
    </form>
  );
}

export function DashboardListGroups({
  folders,
  unfiledItems,
  renderRow,
  folderGroups,
  revealedFolderIds,
  setRevealedFolderIds,
  unfiledTotal,
}: {
  folders: DashboardFolder[];
  unfiledItems: Dashboard[];
  renderRow: (dashboard: Dashboard) => ReactElement;
  folderGroups: { folder: DashboardFolder; dashboards: Dashboard[]; total: number }[];
  revealedFolderIds: ReadonlySet<string>;
  setRevealedFolderIds: Dispatch<SetStateAction<ReadonlySet<string>>>;
  unfiledTotal: number;
}) {
  return (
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
              onToggle={() =>
                setRevealedFolderIds((ids) => {
                  const next = new Set(ids);
                  next.delete(folder.id);
                  return next;
                })
              }
            >
              <ul className="dashboard-list__items">{dashboards.map(renderRow)}</ul>
            </DashboardFolderGroup>
          ))}
          {unfiledItems.length > 0 && (
            <section className="dashboard-list__folder" aria-label="Unfiled">
              <h3 className="dashboard-list__folder-static-title">
                <span className="dashboard-list__folder-name">Unfiled</span>
                <span className="dashboard-list__folder-count">{unfiledTotal}</span>
              </h3>
              <ul className="dashboard-list__items">{unfiledItems.map(renderRow)}</ul>
            </section>
          )}
        </>
      )}
    </div>
  );
}
