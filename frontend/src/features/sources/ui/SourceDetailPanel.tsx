import { Pencil } from "lucide-react";
import { type KeyboardEvent, useEffect, useRef, useState } from "react";

import "./SourceDetailPanel.css";
import { fetchCsvPreview, fetchRestPreview } from "../services/dataSourceService";
import { useAppDispatch } from "../../../hooks/reduxHooks";
import { updateSource } from "../state/sourcesSlice";
import type { DataSource } from "../types/dataSource";
import { labelForKind } from "../utils/labelForKind";
import { WebhookDeliverySection } from "./webhook/WebhookDeliverySection";
import { InlineError } from "../../../shared/chrome/InlineError";
import {
  classifyRequestError,
  type RequestErrorKind,
} from "../../../services/classifyRequestError";
import { DataGrid, TextField } from "../../../shared/ui/index";
import { SchemaFieldViewer } from "../../../shared/ui/SchemaFieldViewer";
import { EmptySchemaAffordance } from "./EmptySchemaAffordance";
import { SourcePreviewSkeleton } from "./SourcePreviewSkeleton";
import { DatasetRowGrid } from "./DatasetRowGrid";
import { DatasetSchemaEditor } from "./DatasetSchemaEditor";
import { EditSourceSettings } from "./EditSourceSettings";
import { SqlTlsWarning } from "./SqlTlsWarning";
import { ICON_SIZE } from "../../../shared/ui/iconSize";
import { useNow } from "../../../hooks/useNow";
import { formatRelativeTime } from "../../../utils/formatRelativeTime";
import { objectLocationText } from "../utils/objectMatchText";
import { PagingStoppedEarlyBadge } from "../../pipelines/ui/TruncatedRowCountBadge";

interface SourceDetailPanelProps {
  source: DataSource;
}

export function SourceDetailPanel({ source }: SourceDetailPanelProps) {
  const dispatch = useAppDispatch();
  const now = useNow(60_000);
  const [previewRows, setPreviewRows] = useState<Record<string, unknown>[] | null>(null);
  const [previewHeaders, setPreviewHeaders] = useState<string[] | undefined>(undefined);
  const [isLoading, setIsLoading] = useState(false);
  // D5a — split from a single `error` state: `previewError` is a real,
  // retryable fetch failure (the `catch` below); `previewUnsupported` is the
  // deterministic "Preview is not supported for <kind> sources" capability
  // message, which is not a failure at all and must never carry Retry (a
  // Retry button that can never succeed is exactly the retry-spam the
  // ticket's AC forbids).
  const [previewError, setPreviewError] = useState<string | null>(null);
  const [previewErrorKind, setPreviewErrorKind] = useState<RequestErrorKind | null>(null);
  const [previewUnsupported, setPreviewUnsupported] = useState<string | null>(null);

  // F-070: rename exists end-to-end in state/API (`updateSource`) but had no
  // UI trigger anywhere in this feature. Wired here rather than on the
  // sidebar's SidebarItemList (the other option the finding names) because
  // that file isn't owned by this package. Mirrors SidebarItemList's own
  // rename affordance: Enter commits, Escape/blur cancels, a failed save
  // stays in edit mode and shows the rejection message inline.
  const [isRenaming, setIsRenaming] = useState(false);
  const [renameValue, setRenameValue] = useState("");
  const [renameInvalid, setRenameInvalid] = useState(false);
  const [renameStatus, setRenameStatus] = useState<"idle" | "saving">("idle");
  const [renameError, setRenameError] = useState<string | null>(null);
  const [isEditingSettings, setIsEditingSettings] = useState(false);
  const renameInputRef = useRef<HTMLInputElement>(null);

  // Selecting a different source while mid-rename must not leave a stale
  // edit open (and definitely must not later commit the wrong source's
  // typed value).
  useEffect(() => {
    setIsRenaming(false);
    setRenameError(null);
    setIsEditingSettings(false);
  }, [source.id]);

  useEffect(() => {
    if (isRenaming && renameStatus === "idle") {
      renameInputRef.current?.focus({ preventScroll: true });
      renameInputRef.current?.select();
    }
  }, [isRenaming, renameStatus]);

  function startRename() {
    setIsRenaming(true);
    setRenameValue(source.name);
    setRenameInvalid(false);
    setRenameStatus("idle");
    setRenameError(null);
  }

  function cancelRename() {
    setIsRenaming(false);
    setRenameInvalid(false);
    setRenameStatus("idle");
    setRenameError(null);
  }

  async function commitRename() {
    const trimmed = renameValue.trim();
    if (trimmed.length === 0) {
      setRenameInvalid(true);
      return;
    }
    if (trimmed === source.name) {
      cancelRename();
      return;
    }
    setRenameStatus("saving");
    setRenameError(null);
    try {
      await dispatch(updateSource({ id: source.id, name: trimmed })).unwrap();
      cancelRename();
    } catch (err) {
      setRenameStatus("idle");
      setRenameError(typeof err === "string" ? err : "Failed to rename source.");
    }
  }

  function handleRenameKeyDown(event: KeyboardEvent<HTMLInputElement>) {
    if (event.key === "Enter") {
      event.preventDefault();
      void commitRename();
    } else if (event.key === "Escape") {
      event.preventDefault();
      cancelRename();
    }
  }

  async function handlePreview() {
    setIsLoading(true);
    setPreviewError(null);
    setPreviewErrorKind(null);
    setPreviewUnsupported(null);
    try {
      if (source.type === "csv" || source.type === "dataset") {
        const result = await fetchCsvPreview(source.id, 25);
        setPreviewHeaders(result.headers);
        setPreviewRows(
          result.rows.map((row) =>
            Object.fromEntries(result.headers.map((h, i) => [h, row[i] ?? null])),
          ),
        );
      } else if (source.type === "rest_api" || source.type === "webhook") {
        // HEL-604: a webhook source's preview reads its stored rows, in the REST preview's shape.
        const result = await fetchRestPreview(source.id);
        setPreviewHeaders(undefined);
        setPreviewRows(result.rows);
      } else {
        // Deterministic capability limitation, not a caught error — never
        // run through classifyRequestError, never Retry-eligible.
        setPreviewUnsupported(`Preview is not supported for ${labelForKind(source.type)} sources.`);
        setPreviewRows(null);
      }
    } catch (err) {
      const classified = classifyRequestError(err, "Failed to fetch preview.");
      setPreviewError(classified.message);
      setPreviewErrorKind(classified.kind);
      setPreviewRows(null);
    } finally {
      setIsLoading(false);
    }
  }

  return (
    <div className="source-detail-panel">
      <div className="source-detail-panel__header">
        <div className="source-detail-panel__title-row">
          {isRenaming ? (
            <TextField
              ref={renameInputRef}
              className="source-detail-panel__rename-input"
              type="text"
              value={renameValue}
              disabled={renameStatus === "saving"}
              aria-label={`Rename ${source.name}`}
              aria-invalid={renameInvalid ? true : undefined}
              onChange={(event) => {
                setRenameValue(event.target.value);
                setRenameInvalid(false);
              }}
              onKeyDown={handleRenameKeyDown}
              onBlur={() => {
                // A disabled input (mid-save) can't hold focus, so React
                // blurs it as a side effect of the save itself — that must
                // not be treated as the user cancelling out.
                if (renameStatus === "saving") return;
                cancelRename();
              }}
            />
          ) : (
            <>
              {/* F-179: long names truncate (CSS ellipsis); `title` restores
                  the full name on hover. */}
              <h3 className="source-detail-panel__name" title={source.name}>
                {source.name}
              </h3>
              <button
                type="button"
                className="source-detail-panel__rename-btn"
                aria-label={`Rename ${source.name}`}
                onClick={startRename}
              >
                <Pencil size={ICON_SIZE.sm} aria-hidden="true" />
              </button>
            </>
          )}
          <span className="source-detail-panel__type">{labelForKind(source.type)}</span>
          {source.type === "s3" && (
            <span className="source-detail-panel__type source-detail-panel__type--location">
              {`${objectLocationText("s3", source.config)} · ${source.config.region}`}
              {source.config.endpoint && ` · ${source.config.endpoint}`}
            </span>
          )}
          {source.type === "gcs" && (
            <span className="source-detail-panel__type source-detail-panel__type--location">
              {`${objectLocationText("gs", source.config)} · Service account: ${source.config.clientEmail}`}
            </span>
          )}
        </div>
        {/* HEL-1080 design.md Decision 7: a dataset-kind source's rows ARE its data —
            `DatasetRowGrid` below replaces the read-only Preview entirely for this kind, so the
            Preview button (which would only duplicate/shadow the editable grid) is hidden here. */}
        {source.type !== "dataset" && (
          <div className="source-detail-panel__header-actions">
            {(source.type === "rest_api" || source.type === "sql") && (
              <button
                type="button"
                className="source-detail-panel__preview-btn"
                aria-expanded={isEditingSettings}
                onClick={() => setIsEditingSettings((open) => !open)}
              >
                Edit settings
              </button>
            )}
            <button
              type="button"
              className="source-detail-panel__preview-btn"
              onClick={() => void handlePreview()}
              disabled={isLoading}
            >
              {isLoading ? "Loading…" : previewRows !== null ? "Reload" : "Preview"}
            </button>
          </div>
        )}
      </div>
      {isRenaming ? <InlineError error={renameError} variant="banner" /> : null}
      {/* HEL-1907: the owner edits a REST/SQL source's settings in place; keyed by id so a different source never inherits a form. */}
      {isEditingSettings && (source.type === "rest_api" || source.type === "sql") ? (
        <EditSourceSettings
          key={source.id}
          source={source}
          onClose={() => setIsEditingSettings(false)}
        />
      ) : null}
      {/* HEL-1864: an insecure SQL source says so whenever it is shown, with the settings form closed (the owner ruling). */}
      {source.type === "sql" && source.config.tlsMode === "insecure" ? <SqlTlsWarning /> : null}
      {/* HEL-1901: the last conclusive paged read of this source stopped after page one without an error. The server
          composes the message; the observed time says how fresh the finding is. Icon + text, never colour alone. */}
      {source.type === "rest_api" && source.pagingWarning ? (
        <div className="source-detail-panel__paging-warning" role="status">
          <PagingStoppedEarlyBadge />
          <span className="source-detail-panel__paging-warning-message">
            {source.pagingWarning.message}
          </span>
          <span className="source-detail-panel__paging-warning-observed">
            Checked {formatRelativeTime(source.pagingWarning.observedAt, now)}
          </span>
        </div>
      ) : null}

      {/* HEL-604: keyed by id, so a token shown for one source never follows the panel to another. */}
      {source.type === "webhook" ? (
        <WebhookDeliverySection
          key={source.id}
          sourceId={source.id}
          rootSelector={source.config.rootSelector}
        />
      ) : null}

      {source.inferredSchema.length > 0 ? (
        <section className="source-detail-panel__schema" aria-label="Inferred schema">
          {/* HEL-1022: a REST source's schema can carry ~200 dotted-path
              fields (e.g. `player.metadata.injury_override_regular_2024_10`
              repeated ~140 times with only the trailing segment varying) --
              `SchemaFieldViewer` groups by namespace, caps each group with a
              "Show all N", and adds a filter box, all skipped entirely for a
              small schema (see its own small-threshold doc). It renders its
              own "Schema  N fields" header when not small, replacing the
              static `<h4>` this section used to always show; a small
              source's table still carries the `aria-label="Inferred
              schema"` on this `<section>`, so the accessible name survives
              either way -- only the always-visible small-count label goes
              away, which is not itself grouping/search chrome. */}
          <SchemaFieldViewer
            title="Schema"
            fields={source.inferredSchema}
            getName={(field) => field.name}
            renderField={(field) => (
              <tr key={field.name}>
                <td className="source-detail-panel__schema-field-name">{field.name}</td>
                <td>{field.dataType}</td>
                <td>{field.nullable ? "yes" : "no"}</td>
              </tr>
            )}
            fieldsContainer={(children) => (
              <div className="source-detail-panel__schema-table-wrapper">
                <table className="source-detail-panel__schema-table">
                  <thead>
                    <tr>
                      <th>Field</th>
                      <th>Type</th>
                      <th>Nullable</th>
                    </tr>
                  </thead>
                  <tbody>{children}</tbody>
                </table>
              </div>
            )}
          />
        </section>
      ) : source.type === "webhook" ? (
        // HEL-604: nothing to refresh or re-upload: the next delivery brings the columns.
        <p className="source-detail-panel__preview-empty">
          Columns appear after the first delivery.
        </p>
      ) : (
        <EmptySchemaAffordance source={source} />
      )}

      {source.type === "dataset" ? (
        // HEL-1080 design.md Decision 7: a dataset source's rows ARE its data — the editable
        // grid REPLACES the read-only Preview section entirely for this kind.
        <>
          <section className="source-detail-panel__schema-edit" aria-label="Schema">
            <h4 className="eyebrow source-detail-panel__section-title">Schema</h4>
            <DatasetSchemaEditor sourceId={source.id} />
          </section>
          <section className="source-detail-panel__rows" aria-label="Rows">
            <h4 className="eyebrow source-detail-panel__section-title">Rows</h4>
            <DatasetRowGrid sourceId={source.id} />
          </section>
        </>
      ) : (
        <section className="source-detail-panel__preview" aria-label="Preview">
          <h4 className="eyebrow source-detail-panel__section-title">Preview</h4>
          {/* D5a — mutually exclusive (both clear together in handlePreview):
              previewUnsupported is a deterministic capability limitation and
              never gets a Retry action; previewError is a real, retryable
              fetch failure. */}
          <InlineError error={previewUnsupported} variant="banner" kind="error" />
          <InlineError
            error={previewError}
            variant="banner"
            kind={previewErrorKind ?? "error"}
            onRetry={() => void handlePreview()}
          />
          {isLoading && previewRows === null && previewUnsupported === null ? (
            // HEL-528 design.md D3/D7 — ONLY the true initial load: `isLoading`
            // is also true on a Reload with rows already populated, and this
            // must not replace an already-resolved `DataGrid` (that's D7's
            // button-label spinner's job, left untouched below).
            <SourcePreviewSkeleton />
          ) : previewRows !== null ? (
            <DataGrid
              variant="preview"
              rows={previewRows}
              columns={previewHeaders?.map((h) => ({ key: h }))}
              emptyText="Source returned no rows."
            />
          ) : previewUnsupported === null ? (
            // Suppressed when previewUnsupported is set (skeptic-final-1.md
            // non-blocking note) — "Click Preview to load a sample" reads as
            // contradictory advice directly beneath a message that already
            // says preview isn't available for this source kind at all.
            <p className="source-detail-panel__preview-empty">
              Click <strong>Preview</strong> to load a sample of this source.
            </p>
          ) : null}
        </section>
      )}
    </div>
  );
}
