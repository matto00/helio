// MobilePipelineActions -- HEL-1582 (design.md D7): the Dry run / Run pipeline pills that replace the sticky footer.
// The bar is the page column's last item, above the glass nav, and the scrolling area (the tab body, or on a phone held
// sideways the area that holds it) ends at its top edge, so no body control can lie under a pill (HEL-2308). Dry run is
// a secondary pill with an OPAQUE surface (DESIGN.md §3 keeps the glass carve-out narrow); Run pipeline is the page's
// only accent fill. A `draft-status` slot precedes the pills, on their line where the width allows and above them
// otherwise; it is empty and takes no space until a draft exists, then reads "Draft · unsaved changes" and the pills are
// Discard and Save & run (HEL-1631).

import { FlaskConical, Play, Trash2 } from "lucide-react";

import { ICON_SIZE } from "../../../../shared/ui/iconSize";
import { StatusChip } from "../../../../shared/ui/StatusChip";
import { canRunFromUi, type PipelineRunRole } from "../../hooks/usePipelineRunRole";
import "./PipelineMobile.css";

export function MobilePipelineActions({
  busy,
  onDryRun,
  onRun,
  runRole,
  draft,
}: {
  /** A run is queued or running: both pills are disabled. */
  busy: boolean;
  onDryRun: () => void;
  onRun: () => void;
  /** HEL-1661: a viewer gets no run pill (Discard and the draft status stay while a draft exists); `pending` renders the empty row. */
  runRole: PipelineRunRole;
  /** HEL-1631: the client-only draft. While `hasDraft` the pills are Discard and Save & run. */
  draft: { hasDraft: boolean; saving: boolean; onDiscard: () => void; onSaveAndRun: () => void };
}) {
  const canRun = canRunFromUi(runRole);

  // A viewer without a draft has nothing to show: no bar, so the tab body keeps the height.
  if (runRole === "viewer" && !draft.hasDraft) return null;

  return (
    <div className="mobile-actions">
      <div className="mobile-actions__slot" data-slot="draft-status">
        {draft.hasDraft && (
          <StatusChip intent="neutral" dot>
            Draft · unsaved changes
          </StatusChip>
        )}
      </div>
      <div
        className="mobile-actions__pills"
        data-run-slot={runRole === "pending" ? "pending" : undefined}
      >
        {draft.hasDraft ? (
          <>
            <button
              type="button"
              className="mobile-pill"
              onClick={draft.onDiscard}
              disabled={draft.saving}
              aria-label="Discard draft"
            >
              <Trash2 aria-hidden="true" size={ICON_SIZE.sm} />
              Discard
            </button>
            {canRun && (
              <button
                type="button"
                className="mobile-pill mobile-pill--primary"
                onClick={draft.onSaveAndRun}
                disabled={draft.saving || busy}
                aria-label="Save and run"
              >
                <Play aria-hidden="true" size={ICON_SIZE.sm} />
                {draft.saving ? "Saving…" : "Save & run"}
              </button>
            )}
          </>
        ) : canRun ? (
          <>
            <button
              type="button"
              className="mobile-pill"
              onClick={onDryRun}
              disabled={busy}
              aria-label="Dry run"
            >
              <FlaskConical aria-hidden="true" size={ICON_SIZE.sm} />
              Dry run
            </button>
            <button
              type="button"
              className="mobile-pill mobile-pill--primary"
              onClick={onRun}
              disabled={busy}
              aria-label="Run pipeline"
            >
              <Play aria-hidden="true" size={ICON_SIZE.sm} />
              Run pipeline
            </button>
          </>
        ) : null}
      </div>
    </div>
  );
}
