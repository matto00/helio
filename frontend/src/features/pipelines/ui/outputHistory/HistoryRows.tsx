import { useMemo } from "react";

import { Spinner } from "../../../../shared/ui";
import type { ColumnDef } from "../../../../shared/ui";
import { formatCapturePair } from "../../../panels/history/formatCaptureTime";
import type { HistoryPoint } from "../../../panels/history/outputHistoryService";
import type { ConditionalFormatRule } from "../../../panels/ui/renderers/conditionalFormatting";
import { TableRenderer } from "../../../panels/ui/renderers/TableRenderer";
import { diffRows, type HistoryRow } from "../../utils/diffRows";
import type { PointRowsState } from "./useOutputHistoryView";

interface HistoryRowsProps {
  outputId: string;
  /** HEL-1490 -- the Output's CURRENT conditional-format rules (already mapped for this table; see
   *  `historyRowRules`). Absent/empty renders the rows exactly as before. */
  rules?: ConditionalFormatRule[];
  selected: HistoryPoint;
  comparison: HistoryPoint | null;
  selectedRows: PointRowsState | undefined;
  comparisonRows: PointRowsState | undefined;
}

// HEL-2258 D19: a live run stores no copy of its rows.
const LIVE_NO_ROWS = "Live runs keep only their numbers, not their rows.";
const isLive = (point: HistoryPoint) => point.triggerSource === "live";

const CHANGE_COLUMN: ColumnDef = {
  key: "__history_change__",
  header: "Change",
  width: 150,
};

/** Marks the Change cell of a ruled Output so `OutputHistoryModal.css` can keep its accent wash over a rule wash. */
const changeCellClassName = () => "output-history__change-cell";

/** HEL-1277 design D6/D7 — the stored rows of the selected point, with the whole-row multiset diff
 *  against the comparison point. The diff exists ONLY when both payloads are loaded: a payload that
 *  is absent, loading or failed disables it and never reads as removed rows. */
export function HistoryRows({
  outputId,
  rules,
  selected,
  comparison,
  selectedRows,
  comparisonRows,
}: HistoryRowsProps) {
  const rows: HistoryRow[] | null = selectedRows?.status === "ready" ? selectedRows.rows : null;
  const diff = useMemo(
    () => (rows && comparisonRows?.status === "ready" ? diffRows(rows, comparisonRows.rows) : null),
    [rows, comparisonRows],
  );
  const hasRules = rules !== undefined && rules.length > 0;
  const leadingColumns = useMemo<ColumnDef[] | undefined>(
    () =>
      diff
        ? [
            {
              ...CHANGE_COLUMN,
              ...(hasRules ? { cellClassName: changeCellClassName } : {}),
              render: (row) => (diff.changed.has(row) ? "New or changed" : ""),
            },
          ]
        : undefined,
    [diff, hasRules],
  );
  const rowClassName = useMemo(
    () =>
      diff
        ? (row: HistoryRow) => (diff.changed.has(row) ? "output-history__row--changed" : undefined)
        : undefined,
    [diff],
  );

  if (selected.hasPayload !== true) {
    return (
      <p className="output-history__note">
        {isLive(selected) ? LIVE_NO_ROWS : "Rows weren\u2019t stored for this run — summary only."}
      </p>
    );
  }
  if (selectedRows?.status === "error") {
    return (
      <p className="output-history__error" role="alert">
        Couldn&rsquo;t load the stored rows for this run.
      </p>
    );
  }
  if (!rows) {
    return (
      <div className="output-history__loading" aria-busy="true">
        <Spinner size="sm" /> Loading stored rows…
      </div>
    );
  }

  let comparisonNote: string | null = null;
  let comparisonError: string | null = null;
  if (comparison) {
    const when = formatCapturePair(selected.capturedAt, comparison.capturedAt).comparison;
    if (comparisonRows?.status === "error") {
      comparisonError = `Couldn’t load the stored rows from ${when} to compare.`;
    } else if (diff) {
      comparisonNote =
        diff.noLongerPresent > 0
          ? `${diff.noLongerPresent.toLocaleString()} ${diff.noLongerPresent === 1 ? "row" : "rows"} from ${when} no longer present`
          : diff.changed.size === 0
            ? `No row changes vs ${when}`
            : null;
    } else if (comparisonRows?.status === "loading") {
      comparisonNote = "Comparing rows…";
    } else {
      const why =
        isLive(comparison) && comparison.hasPayload !== true
          ? "live runs keep only their numbers, not their rows."
          : "rows weren’t stored for one of these runs.";
      comparisonNote = `Row comparison unavailable — ${why}`;
    }
  }

  return (
    <div className="output-history__rows">
      <p className="output-history__caption">All columns stored for this run</p>
      <div className="output-history__table">
        <TableRenderer
          outputId={outputId}
          paginationRows={rows}
          columns={selectedRows?.status === "ready" ? selectedRows.columns : undefined}
          rowsTruncated={false}
          leadingColumns={leadingColumns}
          rowClassName={rowClassName}
          conditionalFormats={rules}
          disablePinning
        />
      </div>
      {comparisonError && (
        <p className="output-history__error" role="alert">
          {comparisonError}
        </p>
      )}
      {comparisonNote && <p className="output-history__note">{comparisonNote}</p>}
    </div>
  );
}
