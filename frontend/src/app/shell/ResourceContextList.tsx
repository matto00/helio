import { FolderPlus, Plus, SearchX, X } from "lucide-react";
import { useEffect, useState } from "react";
import { Link, useParams } from "react-router-dom";

import { useFolderCreateForm } from "../../features/folders/ui/FolderCreateControl";
import { useResourceFolders } from "../../features/folders/ui/useResourceFolders";
import { isSharedPipeline } from "../../features/pipelines/state/pipelineListAccess";
import { fetchScheduledItems } from "../../features/pipelines/state/scheduledItemsSlice";
import {
  fetchPipelines,
  setCreatePipelineModalOpen,
} from "../../features/pipelines/state/pipelinesSlice";
import { fetchSources, setAddSourceModalOpen } from "../../features/sources/state/sourcesSlice";
import { useAppDispatch, useAppSelector } from "../../hooks/reduxHooks";
import { ActionsMenu } from "../../shared/chrome/ActionsMenu";
import { InlineError } from "../../shared/chrome/InlineError";
import { SidebarRowsSkeleton } from "../../shared/chrome/SidebarRowsSkeleton";
import { StatusMessage } from "../../shared/chrome/StatusMessage";
import { FolderGroup, UnfiledGroup } from "../../shared/folders/FolderGroup";
import { MovePicker } from "../../shared/folders/MovePicker";
import { useFolderDrag } from "../../shared/folders/useFolderDrag";
import { useFolderReveal } from "../../shared/folders/useFolderReveal";
import { EmptyState } from "../../shared/ui/EmptyState";
import { IconButton } from "../../shared/ui/IconButton";
import { ICON_SIZE } from "../../shared/ui/iconSize";
import { TextField } from "../../shared/ui/TextField";
import { formatNextRun } from "./formatNextRun";
import "../../features/dashboards/ui/DashboardList.css";

type ContextKind = "pipelines" | "sources";

interface Row {
  id: string;
  name: string;
  meta: string | null;
  to: string;
  /** HEL-2077: shared with the user (a pipeline on a named grant). */
  shared: boolean;
}

const COPY = {
  pipelines: {
    base: "/pipelines",
    folderKind: "pipeline",
    noun: "pipelines",
    addLabel: "New pipeline",
    viewAll: "View all pipelines",
  },
  sources: {
    base: "/sources",
    folderKind: "source",
    noun: "sources",
    addLabel: "Add source",
    viewAll: "View all sources",
  },
} as const;

/** The Pipelines and Sources context lists (HEL-2035): every item the user can see, filtered by name and grouped by the
 *  user's folders of that kind, then Unfiled. A scheduled pipeline shows its next run, and a source the soonest run among
 *  the scheduled pipelines it feeds (both from one `GET /api/pipeline-schedules?include=shared`; a pipeline shared with
 *  the user shows its next run the same way, read-only: nothing here writes a schedule, HEL-2096). Each row has a "Move to…" menu and can
 *  be dragged onto a folder; collapse state is the same server value the overview page shows. */
export function ResourceContextList({ kind }: { kind: ContextKind }) {
  const dispatch = useAppDispatch();
  const { id: routeId } = useParams<{ id: string }>();
  const copy = COPY[kind];
  const folderState = useResourceFolders(copy.folderKind);
  const { folders, folderOf, move, setCollapsed, actionError, clearActionError } = folderState;
  const folderCreate = useFolderCreateForm(folderState, `${kind}-context`);
  const scheduled = useAppSelector((state) => state.scheduledItems);
  const collection = useAppSelector((state) =>
    kind === "pipelines" ? state.pipelines : state.sources,
  );
  const pipelineItems = useAppSelector((state) => state.pipelines.items);
  const currentUserId = useAppSelector((state) => state.auth?.currentUser?.id ?? null);
  const [query, setQuery] = useState("");
  const [movingId, setMovingId] = useState<string | null>(null);
  const drag = useFolderDrag((itemId, folderId) => void move(itemId, folderId));
  const openId = routeId ?? null;
  const { isExpanded, endReveal } = useFolderReveal({
    folders,
    activeItemId: openId,
    activeFolderId: openId === null ? null : folderOf(openId),
  });

  useEffect(() => {
    void dispatch(fetchScheduledItems());
  }, [dispatch]);

  // The breadcrumb and detail pages resolve the open item's name from this collection; load it when never loaded.
  const collectionStatus = collection.status;
  useEffect(() => {
    if (collectionStatus !== "idle") return;
    if (kind === "pipelines") void dispatch(fetchPipelines());
    else void dispatch(fetchSources());
  }, [dispatch, kind, collectionStatus]);

  const meta = new Map<string, string>();
  if (kind === "pipelines") {
    for (const item of scheduled.items) {
      const next = formatNextRun(item.nextRunAt);
      if (next !== null) meta.set(item.pipelineId, `next ${next}`);
    }
  } else {
    for (const item of scheduled.sources) {
      const next = formatNextRun(item.nextRunAt);
      meta.set(
        item.sourceId,
        next === null ? item.pipelineName : `next ${next} · ${item.pipelineName}`,
      );
    }
  }
  // HEL-2077: a pipeline shared with the user is marked like a shared dashboard (sources are never shared).
  const sharedIds = new Set(
    kind === "pipelines"
      ? pipelineItems.filter((p) => isSharedPipeline(p, currentUserId)).map((p) => p.id)
      : [],
  );
  const rows: Row[] = collection.items.map((item) => ({
    id: item.id,
    name: item.name,
    meta: meta.get(item.id) ?? null,
    to: `${copy.base}/${item.id}`,
    shared: sharedIds.has(item.id),
  }));

  const normalized = query.toLowerCase().trim();
  const visible =
    normalized.length === 0 ? rows : rows.filter((r) => r.name.toLowerCase().includes(normalized));
  const hasFolders = folders.length > 0;
  const unfiled = visible.filter((r) => folderOf(r.id) === null);

  function renderRow(row: Row) {
    return (
      <li
        key={row.id}
        className="dashboard-list__item dashboard-list__item--row"
        {...(hasFolders ? drag.itemProps(row.id) : undefined)}
      >
        <div className="dashboard-list__item-row">
          <Link
            to={row.to}
            className="context-list__row"
            aria-current={row.id === openId ? "page" : undefined}
          >
            <span className="context-list__row-title">
              <span className="context-list__row-name">{row.name}</span>
              {row.shared && (
                <>
                  <span className="dashboard-list__shared-badge" aria-hidden="true">
                    Shared
                  </span>
                  <span className="sr-only"> (Shared)</span>
                </>
              )}
            </span>
            {row.meta !== null && <span className="context-list__row-meta">{row.meta}</span>}
          </Link>
          {hasFolders && (
            <ActionsMenu
              label={`${row.name} actions`}
              triggerAttributes={{ "data-move-opener": row.id }}
              items={[
                {
                  label: "Move to…",
                  onClick: () => {
                    clearActionError();
                    setMovingId(row.id);
                  },
                },
              ]}
            />
          )}
        </div>
        {movingId === row.id && (
          <MovePicker
            folders={folders}
            currentFolderId={folderOf(row.id)}
            itemId={row.id}
            itemName={row.name}
            label={`Move ${row.name} to folder`}
            onPick={(folderId) => {
              setMovingId(null);
              return move(row.id, folderId);
            }}
            onCancel={() => setMovingId(null)}
          />
        )}
        {actionError?.itemId === row.id && <InlineError error={actionError.message} />}
      </li>
    );
  }

  const loading =
    (collectionStatus === "idle" || collectionStatus === "loading") && rows.length === 0;

  return (
    <section className="dashboard-list" aria-label={copy.noun} data-move-scope="">
      <header className="dashboard-list__header">
        <span />
        <div className="dashboard-list__header-actions">
          <IconButton
            icon={<FolderPlus size={ICON_SIZE.sm} />}
            variant="secondary"
            size="xs"
            aria-label={folderCreate.open ? "Cancel folder create" : "New folder"}
            onClick={folderCreate.toggle}
          />
          <IconButton
            icon={<Plus size={ICON_SIZE.sm} />}
            variant="secondary"
            size="xs"
            aria-label={copy.addLabel}
            onClick={() =>
              dispatch(
                kind === "pipelines"
                  ? setCreatePipelineModalOpen(true)
                  : setAddSourceModalOpen(true),
              )
            }
          />
        </div>
      </header>
      <div className="dashboard-list__filter">
        <label className="dashboard-list__filter-label" htmlFor={`${kind}-filter-input`}>
          Filter {copy.noun}
        </label>
        <div className="dashboard-list__filter-wrapper">
          <TextField
            id={`${kind}-filter-input`}
            className="dashboard-list__filter-input"
            type="text"
            value={query}
            onChange={(event) => setQuery(event.target.value)}
            placeholder="Search..."
            aria-label={`Filter ${copy.noun} by name`}
          />
          {query.length > 0 && (
            <button
              type="button"
              className="dashboard-list__filter-clear"
              aria-label="Clear filter"
              title="Clear filter"
              onClick={() => setQuery("")}
            >
              <X aria-hidden="true" />
            </button>
          )}
        </div>
      </div>
      {folderCreate.form}
      {folderState.error !== null && <InlineError error={folderState.error} />}
      {loading ? (
        <SidebarRowsSkeleton ariaLabel={`Loading ${copy.noun}…`} />
      ) : collectionStatus === "failed" ? (
        <StatusMessage status="failed" message={collection.error ?? undefined} />
      ) : visible.length === 0 ? (
        <EmptyState
          variant="sidebar"
          icon={<SearchX />}
          title={normalized.length > 0 ? "No matches" : `No ${copy.noun} yet`}
          description={
            normalized.length > 0 ? `No ${copy.noun} match "${query.trim()}".` : `Nothing here yet.`
          }
          cta={
            normalized.length > 0
              ? { label: "Clear filter", onClick: () => setQuery("") }
              : undefined
          }
        />
      ) : (
        <div className="dashboard-list__groups">
          {!hasFolders ? (
            <ul className="dashboard-list__items">{unfiled.map(renderRow)}</ul>
          ) : (
            <>
              {folders
                .map((folder) => ({
                  folder,
                  rows: visible.filter((r) => folderOf(r.id) === folder.id),
                  total: rows.filter((r) => folderOf(r.id) === folder.id).length,
                }))
                .filter((group) => normalized.length === 0 || group.rows.length > 0)
                .map(({ folder, rows: inFolder, total }) => (
                  <FolderGroup
                    key={folder.id}
                    name={folder.name}
                    moveFolderId={folder.id}
                    count={total}
                    expanded={isExpanded(folder)}
                    itemNoun={copy.noun}
                    dropProps={drag.targetProps(folder.id)}
                    isDropTarget={drag.isOver(folder.id)}
                    error={actionError?.itemId === folder.id ? actionError.message : null}
                    onToggle={(collapsed) => {
                      endReveal(folder.id);
                      setCollapsed(folder.id, collapsed);
                    }}
                    onRename={(name) => folderState.renameFolder(folder.id, name)}
                    onDelete={() => folderState.deleteFolder(folder.id)}
                  >
                    <ul className="dashboard-list__items">{inFolder.map(renderRow)}</ul>
                  </FolderGroup>
                ))}
              {(unfiled.length > 0 || drag.dragging) && (
                <UnfiledGroup
                  count={rows.filter((r) => folderOf(r.id) === null).length}
                  dropProps={drag.targetProps(null)}
                  isDropTarget={drag.isOver(null)}
                >
                  <ul className="dashboard-list__items">{unfiled.map(renderRow)}</ul>
                </UnfiledGroup>
              )}
            </>
          )}
        </div>
      )}
      {/* Only on a detail page: on the list page itself the link would point at where you already are. */}
      {openId !== null && (
        <div className="context-list__footer">
          <Link to={copy.base} className="context-list__link">
            {copy.viewAll}
          </Link>
        </div>
      )}
    </section>
  );
}
