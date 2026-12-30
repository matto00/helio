// HEL-824: the Connectors page — list/create/edit/delete, credential entry
// and rotation UX, implicit-Connector presentation, dependent-blocked-delete
// UX, connection-test integration. Built from `shared/ui/` primitives per
// DESIGN.md Decision 4 — a plain table (mirrors `SourcesPage`'s own table
// shape), not `DataGrid` (the row shape — name/kind/host/masked
// credential/dependents/actions — doesn't fit a sortable/filterable grid any
// better than a plain table would).

import { useEffect, useState } from "react";
import { Link2 } from "lucide-react";

import { useAppDispatch, useAppSelector } from "../../../hooks/reduxHooks";
import { useIsNarrowerThan } from "../../../hooks/useIsNarrowerThan";
import { useToast } from "../../toasts/hooks/useToast";
import { EmptyState } from "../../../shared/ui/index";
import { useSortedRows, type SortColumn } from "../../../shared/ui/useSortedRows";
import { SortableTable, type SortableTableColumn } from "../../../shared/ui/SortableTable";
import { PageContentSkeleton } from "../../../shared/ui/PageContentSkeleton";
import { PageShell } from "../../../shared/ui/PageShell";
import { DataSectionTabs } from "../../../shared/chrome/DataSectionTabs";
import { PageStatus } from "../../../shared/ui/PageStatus";
import { FolderCreateControl } from "../../folders/ui/FolderCreateControl";
import { FolderedTableBodies } from "../../folders/ui/FolderedTableBodies";
import { useResourceFolders } from "../../folders/ui/useResourceFolders";
import { connectionTestErrorText } from "../../sources/services/connectionTestErrorText";
import { testConnection } from "../../sources/services/dataSourceService";
import { clearDeleteConflict, deleteConnector, fetchConnectors } from "../state/connectorsSlice";
import type { Connector } from "../types/connector";
import { ConnectorRow, authTypeLabel } from "./ConnectorRow";
import { CreateConnectorModal } from "./CreateConnectorModal";
import { useSignInReturn } from "../hooks/useSignInReturn";
import type { KeptName } from "../signInReturnState";
import { genericBrandOf } from "../brandOfConnector";
import { FALLBACK_CONNECTOR_BRANDS } from "../connectorBrands";
import { EditConnectorModal } from "./EditConnectorModal";
import "./ConnectorsPage.css";

// HEL-1025: a failure toast carries a full readable sentence (status, hint, the connector's name), so it stays longer than the 4 s default.
const TEST_FAILURE_TOAST_MS = 10000;

// HEL-1022 (skeptic REFUTE finding 3): below this width the sticky Actions
// column plus a visible "Test connection" button ate 52% of the table's
// visible clientWidth at 430px, leaving Name and one truncated character of
// Kind. The human's ruling: fold "Test connection" into the `ActionsMenu`
// below this breakpoint (sticky cell shrinks to just the ~44px trigger); at
// and above it, "Test connection" stays a standalone visible button exactly
// as before. Matches the connector-table's own `min-width: 880px` intent --
// 1100px is comfortably above that, so the standalone button never actually
// competes for space up there.
const TEST_CONNECTION_MENU_BREAKPOINT_PX = 1100;

type SortKey = "name" | "kind" | "baseUrl" | "credential" | "dependents" | "updatedAt";

const SORT_COLUMNS: readonly SortColumn<Connector, SortKey>[] = [
  { key: "name", getValue: (c) => c.name },
  { key: "kind", getValue: (c) => c.kind },
  { key: "baseUrl", getValue: (c) => c.baseUrl },
  { key: "credential", getValue: (c) => authTypeLabel(c) },
  { key: "dependents", getValue: (c) => c.dependentCount },
  { key: "updatedAt", getValue: (c) => c.updatedAt },
];

// HEL-1022: the page's default sort key (`updatedAt desc`) must be a visible,
// sortable column, or nothing on first paint shows the user what order
// they're looking at, and sorting away from it leaves no way back. Matches
// `SourceListTable`'s "Updated" column exactly (same relative-time
// formatter, same trailing position).
const HEADER_COLUMNS: readonly SortableTableColumn<SortKey>[] = [
  { key: "name", header: "Name", className: "eyebrow connectors-page__th" },
  { key: "kind", header: "Kind", className: "eyebrow connectors-page__th" },
  { key: "baseUrl", header: "Base URL", className: "eyebrow connectors-page__th" },
  { key: "credential", header: "Credential", className: "eyebrow connectors-page__th" },
  { key: "dependents", header: "Dependents", className: "eyebrow connectors-page__th" },
  { key: "updatedAt", header: "Updated", className: "eyebrow connectors-page__th" },
];

export function ConnectorsPage() {
  const dispatch = useAppDispatch();
  const { push: pushToast } = useToast();
  const { items, status, error, deleteConflict } = useAppSelector((state) => state.connectors);
  const folderState = useResourceFolders("connector");

  // HEL-1022: defaults to most-recently-updated first, matching the
  // backend's own default ordering (`ConnectorRepository.findAll`) for
  // first paint.
  const {
    sortedRows: sortedItems,
    sortState,
    toggleSort,
  } = useSortedRows(items, SORT_COLUMNS, {
    key: "updatedAt",
    direction: "desc",
  });

  const [createOpen, setCreateOpen] = useState(false);
  const [editing, setEditing] = useState<{ connector: Connector; name?: string } | null>(null);
  // The edit form a sign-in left with an unsaved name is opened again, once the list says the Connector still exists.
  const [kept, setKept] = useState<KeptName | null>(null);
  useSignInReturn(setKept);
  if (kept !== null && status === "succeeded") {
    setKept(null);
    const connector = items.find((c) => c.id === kept.connectorId);
    if (connector) setEditing({ connector, name: kept.name });
  }
  const [confirmDeleteId, setConfirmDeleteId] = useState<string | null>(null);
  // HEL-1022: genuinely reactive (matchMedia + resize listener), not a
  // CSS-hidden duplicate -- exactly one of the standalone button / menu item
  // is ever mounted for a given width, so "Test connection" is never
  // reachable twice (or zero times) via keyboard/screen reader at any width.
  const isNarrow = useIsNarrowerThan(TEST_CONNECTION_MENU_BREAKPOINT_PX);

  // HEL-1022: the menu-item path for "Test connection" -- `TestConnectionAffordance`'s own
  // inline pending/success/error UI has nowhere to live once `ActionsMenu` closes the popover on
  // click (`handleItemClick` calls `close()` before `item.onClick()`), so this calls the same
  // `testConnection` service directly and surfaces the result via the existing toast channel
  // (already used for delete) instead. The standalone-button path (>= breakpoint) is untouched --
  // it keeps `TestConnectionAffordance`'s own inline UI exactly as it always has.
  async function handleTestConnectionFromMenu(connector: Connector) {
    try {
      const result = await testConnection("rest_api", { connectorId: connector.id });
      if (result.ok) {
        pushToast({ variant: "success", message: `Connection to "${connector.name}" succeeded.` });
      } else {
        // HEL-1025: the same text the inline affordance shows, led by the connector's name so the toast stays attributable.
        pushToast({
          variant: "error",
          message: `Connection to "${connector.name}" failed: ${connectionTestErrorText(result)}`,
          duration: TEST_FAILURE_TOAST_MS,
        });
      }
    } catch {
      pushToast({
        variant: "error",
        message: `Connection to "${connector.name}" failed: ${connectionTestErrorText(undefined)}`,
        duration: TEST_FAILURE_TOAST_MS,
      });
    }
  }

  useEffect(() => {
    if (status === "idle") {
      void dispatch(fetchConnectors());
    }
  }, [status, dispatch]);

  async function handleDelete(connector: Connector) {
    const result = await dispatch(
      deleteConnector({ id: connector.id, dependentCount: connector.dependentCount }),
    );
    setConfirmDeleteId(null);
    if (deleteConnector.fulfilled.match(result)) {
      pushToast({ variant: "success", message: `Connector "${connector.name}" deleted.` });
    }
  }

  // HEL-1022: this page had no loading branch at all -- during the initial
  // fetch it fell through to the table with a still-empty `items` array,
  // rendering a headers-only table (or, worse, an empty-state flash) instead
  // of the same loading skeleton every other section overview shows. Mirrors
  // `PipelinesPage`/`SourcesPage`'s identical `idle || loading` + empty-items
  // gate (design.md D3/D11 — a `loading`-only gate misses the mount effect's
  // post-paint dispatch and flashes the empty state for one frame).
  const isRetryingConnectors = status === "loading";
  const showConnectorsSkeleton = (status === "idle" || status === "loading") && items.length === 0;

  return (
    <PageShell className="connectors-page">
      <DataSectionTabs />
      {showConnectorsSkeleton && (
        <PageStatus status="loading" variant="skeleton">
          <PageContentSkeleton />
        </PageStatus>
      )}

      {status === "failed" && (
        <PageStatus
          status="failed"
          title="Couldn't load connectors"
          message={error ?? undefined}
          onRetry={() => dispatch(fetchConnectors())}
          retrying={isRetryingConnectors}
        />
      )}

      {!showConnectorsSkeleton &&
        status !== "failed" &&
        (items.length === 0 ? (
          <div className="connectors-page__empty">
            <EmptyState
              icon={<Link2 />}
              title="No connectors yet"
              description="Add a connector to save a credentialed host that data sources can reuse."
              cta={{ label: "Add connector", onClick: () => setCreateOpen(true) }}
            />
          </div>
        ) : (
          <>
            <SortableTable
              tableClassName="connectors-page__table"
              columns={HEADER_COLUMNS}
              sortState={sortState}
              onSort={toggleSort}
              trailingHeaderCells={
                <th className="eyebrow connectors-page__th connectors-page__th--actions">
                  <span className="sr-only">Actions</span>
                </th>
              }
              scrollClassNames={{
                container: "connectors-page__scroll",
                left: "connectors-page__scroll--left",
                right: "connectors-page__scroll--right",
              }}
              // Keyboard-focusable scrollable region: a keyboard user who
              // can't drag a scrollbar can still Tab into the table and use
              // arrow keys to reach a narrow-viewport-only column (e.g.
              // Delete). See `SortableTable.scrollAriaLabel`'s own doc.
              scrollAriaLabel="Connectors table"
            >
              <FolderedTableBodies
                folderState={folderState}
                rows={sortedItems}
                colSpan={7}
                itemNoun="connectors"
                renderRow={(connector, folderRow) => (
                  <ConnectorRow
                    key={connector.id}
                    connector={connector}
                    isNarrow={isNarrow}
                    isConfirmingDelete={confirmDeleteId === connector.id}
                    conflict={deleteConflict[connector.id]}
                    folderRow={folderRow}
                    onEdit={() => setEditing({ connector })}
                    onTestFromMenu={() => void handleTestConnectionFromMenu(connector)}
                    onAskDelete={() => {
                      dispatch(clearDeleteConflict(connector.id));
                      setConfirmDeleteId(connector.id);
                    }}
                    onConfirmDelete={() => void handleDelete(connector)}
                    onCancelDelete={() => setConfirmDeleteId(null)}
                  />
                )}
              />
            </SortableTable>

            {/* Below the list, matching Pipelines/Sources/Metrics. */}
            <div className="connectors-page__toolbar">
              <button
                type="button"
                className="connectors-page__btn connectors-page__btn--primary"
                onClick={() => setCreateOpen(true)}
              >
                Add connector
              </button>
              <FolderCreateControl folderState={folderState} idPrefix="connectors-page" size="md" />
            </div>
          </>
        ))}

      {createOpen && (
        <CreateConnectorModal
          brand={genericBrandOf(FALLBACK_CONNECTOR_BRANDS, "rest_api")}
          onClose={() => setCreateOpen(false)}
          signsInHere
          // HEL-2275: a new sign-in connector goes straight to its sign-in.
          onCreated={(created) => {
            if (created.config.authType === "oauth2_authorization_code") {
              setEditing({ connector: created });
            }
          }}
        />
      )}
      {editing && (
        <EditConnectorModal
          connector={editing.connector}
          initialName={editing.name}
          onClose={() => setEditing(null)}
        />
      )}
    </PageShell>
  );
}
