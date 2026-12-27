import { noteDeleteActivation } from "../../../shared/chrome/rowDeleteFocus";
import { Fragment, useMemo, type MouseEvent, type ReactNode } from "react";
import { Link, useNavigate } from "react-router-dom";

import { useNow } from "../../../hooks/useNow";
import { formatRelativeTime } from "../../../utils/formatRelativeTime";
import { StatusChip } from "../../../shared/ui/StatusChip";
import { useSortedRows, type SortColumn } from "../../../shared/ui/useSortedRows";
import { SortableTable, type SortableTableColumn } from "../../../shared/ui/SortableTable";
import { labelForKind } from "../utils/labelForKind";
import { objectLocationText } from "../utils/objectMatchText";
import type { DataSource, SourceReferenceSummary } from "../types/dataSource";
import { summarizeSourceUsage } from "../utils/sourceReferences";
import { PagingStoppedEarlyBadge } from "../../pipelines/ui/TruncatedRowCountBadge";
import { FolderedTableBodies, type FolderedRowContext } from "../../folders/ui/FolderedTableBodies";
import type { ResourceFoldersController } from "../../folders/ui/useResourceFolders";
import { SqlTlsInsecureBadge } from "./SqlTlsInsecureBadge";
import "./SourceListTable.css";

interface Props {
  sources: DataSource[];
  /** The server's reference summary keyed by source id (HEL-1258). Drives the "Used by" column —
   *  the question a detail-only view could never answer without opening every source in turn. */
  references: Record<string, SourceReferenceSummary>;
  /** False until the summary has loaded: an absent entry then means "unknown", never "Unused". */
  referencesLoaded: boolean;
  /** Called when Delete is chosen on a row (HEL-1574: Delete lives on the overview rows, an owner ruling of
   *  2026-10-14; the page owns the confirm, the reference warning and the conflict notice). */
  onRequestDelete?: (source: DataSource) => void;
  /** A full-width row inserted directly below the row with this id (the delete confirm, the 409 notice or a
   *  refusal). The row's own Delete stays where it is, so a double-click can never land on the confirm. */
  rowExtra?: { id: string; content: ReactNode };
  /** HEL-2035: the caller's source folders. Absent (or with no folder yet) the table is the plain single list. */
  folderState?: ResourceFoldersController;
}

/**
 * Overview table for `/sources`, mirroring `PipelineListTable`'s shape (same
 * scroll-shadow affordance, same whole-row-click navigation, same relative
 * timestamps) so the three section overviews read as one family.
 *
 * `Location` is derived per source kind rather than stored: the config shapes
 * keep their locator under different keys (`config.path` for file-backed
 * kinds, `url`-or-`endpoint` for REST, host/database for SQL) and `dataset` has
 * no config at all. Returning `null` for `dataset` is meaningful, not a gap — a
 * dataset source genuinely has no external location.
 */
function locationFor(source: DataSource): string | null {
  switch (source.type) {
    case "rest_api":
      // Exactly one of `url`/`connectorId` is set (see `RestApiSourceConfig`).
      // A connector-backed source carries no `url` — its locator is the
      // `endpoint` path, resolved against the Connector's base URL, so
      // showing the path alone is the honest answer here rather than
      // inventing an absolute URL this row cannot know.
      return source.config.url ?? source.config.endpoint ?? null;
    case "sql":
      return `${source.config.host}/${source.config.database}`;
    case "csv":
    case "text":
    case "pdf":
    case "image":
      return source.config.path;
    case "bigquery":
      return source.config.projectId;
    case "gcs":
      return objectLocationText("gs", source.config);
    case "s3":
      return objectLocationText("s3", source.config);
    case "twitch":
      return source.config.channel;
    case "snowflake":
      return source.config.account;
    case "dataset":
    case "webhook": // HEL-604: it receives rows; there is no place they are read from.
      return null;
  }
}

type SortKey = "name" | "kind" | "location" | "usedBy" | "updatedAt";

const HEADER_COLUMNS: readonly SortableTableColumn<SortKey>[] = [
  { key: "name", header: "Name", className: "eyebrow" },
  { key: "kind", header: "Kind", className: "eyebrow" },
  { key: "location", header: "Location", className: "eyebrow" },
  { key: "usedBy", header: "Used by", className: "eyebrow" },
  { key: "updatedAt", header: "Updated", className: "eyebrow" },
];

export function SourceListTable({
  sources,
  references,
  referencesLoaded,
  onRequestDelete,
  rowExtra,
  folderState,
}: Props) {
  const showActions = onRequestDelete != null || (folderState?.folders.length ?? 0) > 0;
  const columnCount = showActions ? 6 : 5;
  const navigate = useNavigate();
  const now = useNow(60_000);

  // Columns depend on `references` (a prop, not a static module-level
  // constant like the other three tables) -- the "Used by" column sorts on
  // the total reference count, so it can't be hoisted like theirs.
  // Memoized (HEL-1022 adversarial review finding 4): `useSortedRows`
  // depends on this array's IDENTITY (`useMemo([rows, columns, sortState])`
  // internally) -- an inline array literal here got a fresh identity every
  // render, defeating that memo and re-sorting on every re-render, not just
  // on an actual data/sort-state change.
  const columns: readonly SortColumn<DataSource, SortKey>[] = useMemo(
    () => [
      { key: "name", getValue: (s) => s.name },
      { key: "kind", getValue: (s) => labelForKind(s.type) },
      { key: "location", getValue: (s) => locationFor(s) },
      {
        key: "usedBy",
        getValue: (s) => summarizeSourceUsage(references[s.id], referencesLoaded).total,
      },
      { key: "updatedAt", getValue: (s) => s.updatedAt },
    ],
    [references, referencesLoaded],
  );

  // HEL-1022: defaults to most-recently-updated first, matching the
  // "Updated" column and the backend's own default ordering for first paint.
  const {
    sortedRows: sortedSources,
    sortState,
    toggleSort,
  } = useSortedRows(sources, columns, {
    key: "updatedAt",
    direction: "desc",
  });

  // Whole-row click to match the row hover affordance, skipping clicks that
  // originated on an interactive descendant so the row never double-navigates
  // (the same guard `PipelineListTable.handleRowClick` documents).
  function handleRowClick(sourceId: string) {
    return (event: MouseEvent<HTMLTableRowElement>) => {
      // Ignored: a click on an interactive descendant, anywhere in the actions cell, and the second click of a
      // double-click (HEL-1604: the first click opens the delete confirm; the second must not navigate away).
      if (event.detail > 1) return;
      if ((event.target as HTMLElement).closest("a, button, .source-list-table__td--actions"))
        return;
      navigate(`/sources/${sourceId}`);
    };
  }

  return (
    <SortableTable
      // HEL-2106: keyed off "has any folder", not "a folder holds an item": an empty folder's header is pinned too.
      tableClassName={
        (folderState?.folders.length ?? 0) > 0
          ? "source-list-table source-list-table--foldered"
          : "source-list-table"
      }
      columns={HEADER_COLUMNS}
      sortState={sortState}
      onSort={toggleSort}
      trailingHeaderCells={
        showActions && (
          <th className="eyebrow">
            <span className="sr-only">Actions</span>
          </th>
        )
      }
      scrollClassNames={{
        container: "source-list-table__scroll",
        left: "source-list-table__scroll--left",
        right: "source-list-table__scroll--right",
      }}
    >
      <FolderedTableBodies
        folderState={folderState}
        rows={sortedSources}
        colSpan={columnCount}
        itemNoun="sources"
        renderRow={(source, folderRow: FolderedRowContext) => {
          const location = locationFor(source);
          const usage = summarizeSourceUsage(references[source.id], referencesLoaded);
          return (
            <Fragment key={source.id}>
              <tr
                className="source-list-table__row"
                onClick={handleRowClick(source.id)}
                {...folderRow.dragProps}
              >
                <td>
                  <Link className="source-list-table__name" to={`/sources/${source.id}`}>
                    {source.name}
                  </Link>
                  {source.type === "rest_api" && source.pagingWarning ? (
                    <PagingStoppedEarlyBadge message={source.pagingWarning.message} />
                  ) : null}
                  {source.type === "sql" && source.config.tlsMode === "insecure" ? (
                    <SqlTlsInsecureBadge />
                  ) : null}
                </td>
                <td>
                  <StatusChip intent="neutral">{labelForKind(source.type)}</StatusChip>
                </td>
                <td>
                  {location === null ? (
                    <span className="source-list-table__muted">—</span>
                  ) : (
                    /* `title` carries the untruncated value: a REST URL or a
                       SQL host/database routinely exceeds the column, and the
                       cell clips rather than wrapping the row to two lines. */
                    <span className="source-list-table__location" title={location}>
                      {location}
                    </span>
                  )}
                </td>
                <td>
                  {usage.total === 0 ? (
                    <span className="source-list-table__muted">{usage.label}</span>
                  ) : (
                    <span title={usage.title}>{usage.label}</span>
                  )}
                </td>
                <td className="source-list-table__muted">
                  {formatRelativeTime(source.updatedAt, now)}
                </td>
                {showActions && (
                  <td className="source-list-table__td--actions">
                    {folderRow.canMove && (
                      <button
                        type="button"
                        className="source-list-table__move-btn"
                        data-move-opener={source.id}
                        onClick={folderRow.startMove}
                        aria-label={`Move ${source.name}`}
                      >
                        Move to
                      </button>
                    )}
                    {onRequestDelete != null && (
                      <button
                        type="button"
                        className="source-list-table__delete-btn"
                        onClick={(event) => {
                          noteDeleteActivation(event.detail, event.currentTarget);
                          onRequestDelete(source);
                        }}
                        aria-label={`Delete ${source.name}`}
                      >
                        Delete
                      </button>
                    )}
                  </td>
                )}
              </tr>
              {rowExtra?.id === source.id && (
                <tr className="source-list-table__extra-row">
                  <td className="source-list-table__extra-cell" colSpan={columnCount}>
                    {rowExtra.content}
                  </td>
                </tr>
              )}
            </Fragment>
          );
        }}
      />
    </SortableTable>
  );
}
