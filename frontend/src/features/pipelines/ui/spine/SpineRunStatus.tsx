// SpineRunStatus + SpineLastRunMeta -- HEL-1579 (design.md D3): the header's run status chip and
// "N rows written · <relative>" metadata, moved from the footer with the same text and accessible names.
// The in-session status (SSE / redux) wins; otherwise the persisted latest run's Succeeded/Failed chip.

import { StatusChip } from "../../../../shared/ui/StatusChip";
import { formatRelativeTime } from "../../../../utils/formatRelativeTime";
import type { RunStatusEventData } from "../../hooks/usePipelineRunEvents";
import { TruncatedRowCountBadge } from "../TruncatedRowCountBadge";

export interface SpineRunState {
  sseStatus: RunStatusEventData["status"] | null;
  sseRowCount: number | null;
  sseErrorLog: string | null;
  /** HEL-1643: the run-events stream is down, so a non-terminal `sseStatus` may be out of date. */
  sseStale: boolean;
  runStatus: string | null;
  runError: string | null;
  runIsDry: boolean | null;
  // The run response's total row count (HEL-1696), not the number of its (at most 10) preview rows.
  runRowCount: number | null;
}

export function SpineRunStatus({
  run,
  lastRunStatus,
}: {
  run: SpineRunState;
  lastRunStatus: "succeeded" | "failed" | null;
}) {
  // HEL-1643 (design D5): a terminal run POST result means the watched run is over (every page-initiated run resets
  // redux to `queued` on `pending`), so it wins over a stream status that is still non-terminal -- stale or not.
  const sseInFlight = run.sseStatus === "queued" || run.sseStatus === "running";
  const runPostTerminal = run.runStatus === "succeeded" || run.runStatus === "failed";
  const displayStatus =
    sseInFlight && runPostTerminal ? run.runStatus : (run.sseStatus ?? run.runStatus);
  // A stale stream cannot be trusted to still say `running`: say so (visible label and accessible name).
  const reconnecting = run.sseStale && (displayStatus === "queued" || displayStatus === "running");
  if (displayStatus !== null) {
    // A Save & run settles with no run response in hand (`runRowCount` stays null): the count is then not claimed.
    const displayRowCount = run.sseRowCount ?? run.runRowCount;
    const displayErrorLog = run.sseErrorLog ?? run.runError;
    return (
      <span
        className={`spine-header__run-status spine-header__run-status--${displayStatus}`}
        aria-label={`Run status: ${displayStatus}${reconnecting ? ", live updates reconnecting" : ""}`}
        // The label ellipsizes in a narrow header; a failed run's full error stays reachable here (HEL-1582).
        title={displayStatus === "failed" && displayErrorLog ? displayErrorLog : undefined}
      >
        {displayStatus === "queued" && `Queued…${reconnecting ? " (reconnecting)" : ""}`}
        {displayStatus === "running" && `Running…${reconnecting ? " (reconnecting)" : ""}`}
        {displayStatus === "succeeded" &&
          (run.runIsDry
            ? `Preview: ${displayRowCount ?? 0} rows`
            : displayRowCount === null
              ? "Snapshot replaced"
              : `Snapshot replaced: ${displayRowCount} rows`)}
        {displayStatus === "dry_run" && `Preview: ${displayRowCount ?? 0} rows`}
        {displayStatus === "failed" && `Failed${displayErrorLog ? `: ${displayErrorLog}` : ""}`}
      </span>
    );
  }
  // The wire omits a null field (spray-json drops `None`), so absent reads as `undefined`, not `null`.
  if (lastRunStatus == null) return null;
  return (
    // Narrow desktop shows only the dot: the label becomes visually hidden (still its accessible name).
    <StatusChip intent={lastRunStatus === "succeeded" ? "success" : "error"} dot>
      <span className="spine-header__status-label">
        {lastRunStatus === "succeeded" ? "Succeeded" : "Failed"}
      </span>
    </StatusChip>
  );
}

export function SpineLastRunMeta({
  lastRunAt,
  lastRunRowCount,
  lastRunTruncated,
}: {
  lastRunAt: string | null;
  lastRunRowCount: number | null;
  lastRunTruncated: boolean | null;
}) {
  if (lastRunAt == null) return null;
  const full = `${lastRunRowCount != null ? `${lastRunRowCount.toLocaleString()} rows written · ` : ""}${formatRelativeTime(lastRunAt)}${
    lastRunTruncated === true && lastRunRowCount != null ? " · Partial (source not fully read)" : ""
  }`;
  return (
    // In a narrow header the row-count part drops out whole (never cut); the full figures stay in the title.
    <span className="spine-header__meta" aria-label="Last run metadata" title={full}>
      {/* The row count is shown whole or not at all; the relative time never shrinks away (HEL-1668). */}
      <span className="spine-header__meta-text">
        {lastRunRowCount != null && (
          <>
            <span className="spine-header__meta-count">{`${lastRunRowCount.toLocaleString()} rows written ·`}</span>{" "}
          </>
        )}
        <span className="spine-header__meta-time">{formatRelativeTime(lastRunAt)}</span>
      </span>
      {/* HEL-873: icon + text, never colour alone; complete and not-recorded both render nothing. */}
      {lastRunTruncated === true && lastRunRowCount != null && <TruncatedRowCountBadge />}
    </span>
  );
}
