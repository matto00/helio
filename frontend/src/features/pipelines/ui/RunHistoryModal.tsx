import { useState } from "react";

import "./RunHistoryModal.css";
import type { AssertionSummary, PipelineRunRecord } from "../types/pipelineStep";
import { Modal } from "../../../shared/ui/Modal";
import { EmptyState } from "../../../shared/ui/EmptyState";
import { PageStatus } from "../../../shared/ui/PageStatus";
import { StatusChip } from "../../../shared/ui/StatusChip";
import { PagingStoppedEarlyBadge, TruncatedRowCountBadge } from "./TruncatedRowCountBadge";
import { RotateCcwClock } from "lucide-react";
import { triggerSourceLabel } from "../utils/triggerSourceLabel";
import type { RunHistoryView } from "../hooks/useRunHistory";

function formatDuration(startedAt: string, completedAt: string | null): string {
  if (!completedAt) return "—";
  const ms = new Date(completedAt).getTime() - new Date(startedAt).getTime();
  if (ms < 1000) return `${ms}ms`;
  const s = Math.floor(ms / 1000);
  if (s < 60) return `${s}s`;
  const m = Math.floor(s / 60);
  return `${m}m ${s % 60}s`;
}

// HEL sweep F-137: run status now reuses the shared `StatusChip` primitive
// (was a bespoke `.run-history-modal__status` recipe with its own casing —
// one of three independently-drifted status recipes/casings in this
// feature). Label + intent kept in one map so every status renders with a
// single, sentence-cased vocabulary across this modal.
const STATUS_LABELS: Record<PipelineRunRecord["status"], string> = {
  succeeded: "Succeeded",
  failed: "Failed",
  running: "Running…",
  queued: "Queued…",
  dry_run: "Dry run",
};

const STATUS_INTENTS: Record<
  PipelineRunRecord["status"],
  "success" | "error" | "accent" | "neutral"
> = {
  succeeded: "success",
  failed: "error",
  running: "accent",
  queued: "accent",
  dry_run: "neutral",
};

function StatusBadge({ status }: { status: PipelineRunRecord["status"] }) {
  return (
    <StatusChip intent={STATUS_INTENTS[status]} dashed={status === "dry_run"}>
      {STATUS_LABELS[status]}
    </StatusChip>
  );
}

function TriggerSourceBadge({
  triggerSource,
}: {
  triggerSource: PipelineRunRecord["triggerSource"];
}) {
  return (
    <span className={`run-history-modal__trigger run-history-modal__trigger--${triggerSource}`}>
      {triggerSourceLabel(triggerSource)}
    </span>
  );
}

// HEL-576: only rendered when at least one rule was evaluated — a
// zero-valued summary means the pipeline had no `assert` steps at all, and
// showing "0 passed, 0 error, 0 warn" on every ordinary run would be pure
// noise (DESIGN.md §0: "nothing gratuitous").
function AssertionSummaryBadge({ summary }: { summary: AssertionSummary }) {
  const total = summary.passed + summary.warnFailed + summary.errorFailed;
  if (total === 0) return null;
  return (
    <span className="run-history-modal__assertions">
      {summary.passed} passed
      {summary.errorFailed > 0 && (
        <span className="run-history-modal__assertions-error"> · {summary.errorFailed} error</span>
      )}
      {summary.warnFailed > 0 && (
        <span className="run-history-modal__assertions-warn"> · {summary.warnFailed} warn</span>
      )}
    </span>
  );
}

function AssertionFailureList({ summary }: { summary: AssertionSummary }) {
  if (summary.failures.length === 0) return null;
  return (
    <ul className="run-history-modal__assertion-failures">
      {summary.failures.map((failure, idx) => (
        <li
          key={`${failure.kind}-${failure.field ?? ""}-${idx}`}
          className={`run-history-modal__assertion-failure run-history-modal__assertion-failure--${failure.severity}`}
        >
          <span className="run-history-modal__assertion-failure-kind">
            {failure.kind}
            {failure.field ? ` (${failure.field})` : ""}
          </span>
          {failure.message && (
            <span className="run-history-modal__assertion-failure-message">{failure.message}</span>
          )}
        </li>
      ))}
    </ul>
  );
}

function RunRow({ run }: { run: PipelineRunRecord }) {
  const [expanded, setExpanded] = useState(false);
  // HEL-576 (design.md Decision 10): broadened from `status === "failed" &&
  // errorLog` alone so a successful run with warn/error assertion failures
  // (or a blocked run whose failing rules are the whole story) can also be
  // expanded.
  const hasFailingAssertions = run.assertions.failures.length > 0;
  const canExpand = (run.status === "failed" && Boolean(run.errorLog)) || hasFailingAssertions;
  return (
    <div className="run-history-modal__row">
      <div className="run-history-modal__row-summary">
        <span className="run-history-modal__row-time">
          {new Date(run.startedAt).toLocaleString()}
        </span>
        <span className="run-history-modal__row-duration">
          {formatDuration(run.startedAt, run.completedAt)}
        </span>
        <span className="run-history-modal__row-count">
          {run.rowCount != null ? `${run.rowCount.toLocaleString()} rows` : "—"}
          {/* HEL-873 (design.md Decision 4): icon + text, never colour alone. `truncation`
              absent (not recorded) and `truncated: false` (complete) both render nothing extra. */}
          {run.truncation?.truncated === true && <TruncatedRowCountBadge />}
        </span>
        <StatusBadge status={run.status} />
        <TriggerSourceBadge triggerSource={run.triggerSource} />
        <AssertionSummaryBadge summary={run.assertions} />
        {canExpand && (
          <button
            type="button"
            className="run-history-modal__row-toggle"
            onClick={() => setExpanded((v) => !v)}
            aria-expanded={expanded}
          >
            {expanded ? "Hide log" : "Show log"}
          </button>
        )}
      </div>
      {/* HEL-1901: a paged source that stopped after page one without an error, one line per source with the server's
          own message. `pagingStops` absent (not recorded) and `[]` (recorded, none) both render nothing. */}
      {run.truncation?.pagingStops && run.truncation.pagingStops.length > 0 && (
        <ul className="run-history-modal__paging-stops" aria-label="Paging stopped early">
          {run.truncation.pagingStops.map((stop, idx) => (
            <li
              key={`${stop.dataSourceName}-${stop.reason}-${idx}`}
              className="run-history-modal__paging-stop"
            >
              <PagingStoppedEarlyBadge />
              <span>
                {stop.dataSourceName}: {stop.message}
              </span>
            </li>
          ))}
        </ul>
      )}
      {expanded && (
        <>
          {run.errorLog && <pre className="run-history-modal__row-error">{run.errorLog}</pre>}
          <AssertionFailureList summary={run.assertions} />
        </>
      )}
    </div>
  );
}

interface RunHistoryListProps {
  runs: PipelineRunRecord[];
  /** HEL-1354: `fresh` = `runs` was loaded for this page open; otherwise the fetch is in flight
   *  (`loading`) or has failed (`failed`) — neither may claim "No runs recorded yet". */
  view: RunHistoryView;
  onRetry: () => void;
  /** HEL-1661: false for a viewer, who cannot run: the empty state then does not invite them to. Default true. */
  canRun?: boolean;
}

/** The run rows with their loading / failed / empty states. Shared by the desktop Run history modal and the
 *  phone's inline Runs tab (HEL-1582), so both show the same list. */
export function RunHistoryList({ runs, view, onRetry, canRun = false }: RunHistoryListProps) {
  return (
    <div className="run-history-modal__list">
      {view === "loading" ? (
        <PageStatus status="loading" size="section" loadingLabel="Loading run history" />
      ) : view === "failed" ? (
        <PageStatus
          status="failed"
          size="section"
          message="Couldn't load run history."
          onRetry={onRetry}
        />
      ) : runs.length === 0 ? (
        <EmptyState
          variant="sidebar"
          icon={<RotateCcwClock />}
          title="No runs recorded yet"
          description={
            canRun ? "Run or dry-run this pipeline to see its history here." : "No runs yet."
          }
        />
      ) : (
        runs.map((run) => <RunRow key={run.id} run={run} />)
      )}
    </div>
  );
}

interface RunHistoryModalProps extends RunHistoryListProps {
  onClose: () => void;
}

export function RunHistoryModal({ runs, view, onRetry, onClose, canRun }: RunHistoryModalProps) {
  return (
    <Modal
      open
      title={view === "fresh" ? `Run history (${runs.length})` : "Run history"}
      size="lg"
      ariaLabel="Run history"
      onClose={onClose}
    >
      <RunHistoryList runs={runs} view={view} onRetry={onRetry} canRun={canRun} />
    </Modal>
  );
}
