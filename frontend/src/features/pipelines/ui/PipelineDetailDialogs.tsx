// PipelineDetailDialogs -- HEL-1579: the dialogs the pipeline detail page opens (Output editor sheet, Output
// History view, run history, share, schedule), rendered as a SIBLING of whichever layout is showing (the phone's
// river view or the desktop step spine) rather than inside it. A layout that is swapped by crossing the 768px
// phone boundary (a window resize, a device rotation) therefore does not unmount an open dialog and lose its
// state (a History scrubber position, a half-typed Output name). All state lives in `usePipelineDetailPage`.

import { memo, useMemo } from "react";

import { useLatestCallback } from "../hooks/useLatestCallback";
import { canRunFromUi } from "../hooks/usePipelineRunRole";
import type { usePipelineDetailPage } from "../hooks/usePipelineDetailPage";
import { OutputEditorSheet } from "./outputEditor/OutputEditorSheet";
import type { OutputSheetDraft } from "./outputEditor/outputSheetDraft";
import { OutputHistoryModal } from "./outputHistory/OutputHistoryModal";
import { PipelineScheduleDialog } from "./schedule/PipelineScheduleDialog";
import { PipelineShareDialog } from "./PipelineShareDialog";
import { RunHistoryModal } from "./RunHistoryModal";

type PipelinePageState = ReturnType<typeof usePipelineDetailPage>;

/** Page fields that change identity on every draft edit and that the closed dialogs do not read. `steps` is read only by the
 *  Output sheet, so it counts again while that sheet is open; `draft` is read only for `hasDraft`. Any other field is compared
 *  by identity, so a field this host starts reading later is never stale: it is not on this list. */
function isEditVolatile(key: string): boolean {
  return (
    key === "steps" ||
    key === "draft" ||
    key === "draftOutputs" ||
    key === "draftOutputEditedIds" ||
    key === "laneGraph" ||
    key === "draftSave"
  );
}

function samePageForDialogs(prev: { page: PipelinePageState }, next: { page: PipelinePageState }) {
  const a = prev.page;
  const b = next.page;
  if (a === b) return true;
  if (a.draft.hasDraft !== b.draft.hasDraft) return false;
  if (b.outputSheet !== null && a.steps !== b.steps) return false;
  const keys = Object.keys(b) as (keyof PipelinePageState)[];
  if (Object.keys(a).length !== keys.length) return false;
  return keys.every((k) => isEditVolatile(k) || a[k] === b[k]);
}

export const PipelineDetailDialogs = memo(function PipelineDetailDialogs({
  page,
}: {
  page: PipelinePageState;
}) {
  const { id } = page;
  // Stable, so the memoised Share and Schedule dialogs (mounted while closed) skip a draft edit's render.
  const closeShare = useLatestCallback(() => page.setShareOpen(false));
  const closeSchedule = useLatestCallback(() => page.setScheduleOpen(false));
  // HEL-1733: while a draft exists the sheet records draft entries and reads the draft; with none it keeps its immediate path.
  const { setSheetNodeStepId } = page;
  const hasDraft = page.draft.hasDraft;
  const sheetFrames = page.sheetDraftNode?.frames ?? null;
  const sheetDraft = useMemo<OutputSheetDraft | undefined>(
    () =>
      hasDraft
        ? {
            pipelineName: page.pipelineName,
            roots: page.roots,
            onNodeChange: setSheetNodeStepId,
          }
        : undefined,
    [hasDraft, page.pipelineName, page.roots, setSheetNodeStepId],
  );
  // HEL-2288: the frames are read apart from the draft: a billed node previews from them without one.
  const sheetSample = useMemo(
    () => ({ frames: sheetFrames, roots: page.roots }),
    [sheetFrames, page.roots],
  );
  return (
    <>
      {/* ── Output editor sheet (task 5.1) ── */}
      {page.outputSheet && (
        <OutputEditorSheet
          // Remount per Output (create mode keyed by its target step) so a `?outputId=` swap
          // reseeds ALL of the sheet's state, not just name/kind/step.
          key={page.outputSheet.output?.id ?? `create:${page.outputSheet.createTargetStepId ?? ""}`}
          open
          onClose={page.handleCloseOutputSheet}
          pipelineId={id ?? ""}
          output={page.outputSheet.output}
          createTargetStepId={page.outputSheet.createTargetStepId}
          steps={page.steps}
          onAddAsTailWithAggregate={page.handleAddOutputViaAggregateTail}
          onRunPipeline={
            canRunFromUi(page.runRole) ? () => void page.handleRunPipeline() : undefined
          }
          actions={{
            create: page.handleCreateOutput,
            update: page.handleUpdateOutput,
            remove: page.handleDeleteOutput,
          }}
          draft={sheetDraft}
          sample={sheetSample}
          isPipelineOwner={page.isOwner}
          readOnly={!page.canEdit}
        />
      )}

      {/* ── Output history view (HEL-1277) ── */}
      {page.historyOutput && (
        <OutputHistoryModal
          key={page.historyOutput.id}
          output={page.historyOutput}
          onClose={page.handleCloseOutputHistory}
          readOnly={!page.canEdit}
        />
      )}

      {/* ── Run history modal (opened from the header's actions menu) ── */}
      {page.historyOpen && (
        <RunHistoryModal
          runs={page.runs}
          view={page.runHistoryView}
          onRetry={page.retryRunHistory}
          canRun={canRunFromUi(page.runRole)}
          onClose={page.closeRunHistory}
        />
      )}

      {/* ── Share dialog (owner-only) ── */}
      {id && (
        <PipelineShareDialog
          pipelineId={id}
          pipelineName={page.pipelineName}
          open={page.shareOpen}
          onClose={closeShare}
        />
      )}

      {/* ── Schedule dialog ── */}
      {id && (
        <PipelineScheduleDialog
          pipelineId={id}
          schedule={page.pipelineSchedule}
          roots={page.roots}
          // HEL-1837: only the owner opens it (a schedule write is owner-only; the entries are hidden for everyone else).
          open={page.scheduleOpen && page.canEdit && page.isOwner}
          onClose={closeSchedule}
        />
      )}
    </>
  );
}, samePageForDialogs);
