// PipelineSpineLayout -- HEL-1579 (design.md D1/D2): the desktop pipeline page body. One compact header,
// then three grid regions: the step spine (left), the selected step's focused editor above its preview
// table (centre) and the `live-output` track holding the live Output column (HEL-1632; a collapsible section under the
// centre column when the page is too narrow for three).
// It owns only the selection, the save seam and the preview dedupe; all state and handlers come from
// `usePipelineDetailPage()` (the same result the phone layout reads, so no handler is duplicated).

import { GitBranch } from "lucide-react";
import { useCallback, useMemo, useRef, useState } from "react";

import { useAppSelector } from "../../../../hooks/reduxHooks";
import { EmptyState } from "../../../../shared/ui/EmptyState";
import { PageStatus } from "../../../../shared/ui/PageStatus";
import { useDisplayedOutputNodeIds } from "../../hooks/useDisplayedOutputNodeIds";
import { useLatestCallback } from "../../hooks/useLatestCallback";
import { usePipelineDraftPresentation } from "../../hooks/usePipelineDraftPresentation";
import { canRunFromUi } from "../../hooks/usePipelineRunRole";
import { useStepSaveSeam } from "../../hooks/useStepSaveSeam";
import type { usePipelineDetailPage } from "../../hooks/usePipelineDetailPage";
import { selectAfterRemoval, useStepSelection } from "../../hooks/useStepSelection";
import { createInFlightDedupe } from "../../state/inFlightDedupe";
import type { OutputPick } from "../../state/liveOutput/resolveDisplayedOutput";
import { StepSaveContext } from "../../state/stepSaveContext";
import { stepRowCount, stepRowCountSource } from "../../state/stepRowCount";
import { stepRenderKey } from "../../state/stepTree";
import { PipelineDraftNotices } from "../PipelineDraftNotices";
import { PipelineRiverSkeleton } from "../PipelineRiverSkeleton";
import { StepCardFocused } from "../StepCardFocused";
import { VIEWER_COPY, copyFor } from "../viewerCopy";
import { useThreeColumnLayout } from "../liveOutput/useThreeColumnLayout";
import { PipelineSpine } from "./PipelineSpine";
import { PipelineSpineHeader } from "./PipelineSpineHeader";
import { SpineOutputSlot } from "./SpineOutputSlot";
import {
  EDITOR_PANE_ID,
  EditorSplitHandle,
  SPINE_PANE_ID,
  SpineStepsHandle,
} from "./SpinePaneHandles";
import { usePaneSizeController } from "./usePaneSizeController";
import { useSpineStepActions } from "./useSpineStepActions";
import { SpineStatusStrip } from "./SpineStatusStrip";
import { StepPreviewTable } from "./StepPreviewTable";
import "./PipelineSpineLayout.css";
import "./PipelineSpineAccent.css";

/** Shown in place of the spine when this mount's steps fetch failed (HEL-1501); the raw rejection
 *  text is not user copy. */
const STEPS_LOAD_ERROR = "Couldn't load this pipeline's steps.";

export type PipelinePageState = ReturnType<typeof usePipelineDetailPage>;

export function PipelineSpineLayout({ page }: { page: PipelinePageState }) {
  const {
    id,
    steps,
    laneGraph,
    roots,
    currentPipeline,
    stepsLoading,
    stepsFailed,
    runStepRowCounts,
    outputName,
    editingOutputName,
  } = page;
  const pipelineId = id ?? "";
  const stepsLoaded = !stepsLoading && !stepsFailed;
  const firstRootId = roots[0]?.id;

  const { selectedStepId, selectStep } = useStepSelection({
    steps,
    laneGraph,
    firstRootId,
    stepsLoaded,
  });
  const { contextValue, tracker, stepSaveErrors } = useStepSaveSeam(steps);
  const [dedupe] = useState(createInFlightDedupe);
  const actions = useSpineStepActions({
    laneGraph,
    roots,
    onAddStep: page.handleAddStep,
    onInsertStep: (opType, index) => void page.handleInsertStep(opType, index),
    onAddLaneStep: (opType, parentStepId) => void page.handleAddLaneStep(opType, parentStepId),
    onAddOutput: page.handleAddOutput,
    onAddRoot: (sourceId) => void page.handleAddRoot(sourceId),
    onInstantiateShape: page.handleInstantiateShape,
    onReorderSteps: page.handleReorderSteps,
    structuralBlockedReason: page.draftBlockReason,
    outputBlockedReason: page.draftOutputBlockReason,
    canEdit: page.canEdit,
  });
  // The explicit Output pick lives here so the displayed Output's node rides on the draft request (HEL-1705).
  const [outputPick, setOutputPick] = useState<OutputPick | null>(null);
  const outputNodeStepIds = useDisplayedOutputNodeIds(
    page.draftOutputs,
    outputPick,
    selectedStepId,
    page.sheetNodeStepId,
    page.outputPickRemap,
  );
  const presentation = usePipelineDraftPresentation(page, selectedStepId, outputNodeStepIds);
  const bodyRef = useRef<HTMLDivElement>(null);
  const threeColumns = useThreeColumnLayout(bodyRef);
  // HEL-2033: the pane sizes live in an external store the handles subscribe to; this component never re-renders for one.
  const userId = useAppSelector((state) => state.auth.currentUser?.id ?? null);
  const paneSizes = usePaneSizeController(bodyRef, threeColumns ? "column" : "disclosure", userId);
  // The narrow-desktop Output section is collapsed until opened, per page session.
  const [outputOpen, setOutputOpen] = useState(false);
  // Stable, so the memoised Output view is not re-rendered by a new function identity on every edit.
  const toggleOutput = useCallback(() => setOutputOpen((open) => !open), []);

  const selectedStep =
    selectedStepId !== null ? steps.find((s) => s.id === selectedStepId) : undefined;
  const selectedDraftSchema = selectedStep ? presentation.inputSchemaFor(selectedStep) : null;
  const selectedLane = selectedStep
    ? laneGraph.lanes.find((l) => l.id === laneGraph.laneOfStepId[selectedStep.id])
    : undefined;
  const selectedIndex = selectedLane
    ? selectedLane.steps.findIndex((s) => s.id === selectedStepId)
    : -1;

  // The saved-preview fetch follows the SAVED enabled flags, so a draft toggle never refetches (design.md D7a).
  const enabledBits = presentation.savedEnabledBits;

  // Counts: the in-session run's, else the persisted latest run's (design.md D9). Truncation context
  // follows whichever source is shown (`pipeline-run-truncation-reporting`).
  const persistedCounts = currentPipeline?.lastRunStepRowCounts ?? null;
  const countsSource = stepRowCountSource(runStepRowCounts, persistedCounts);
  const countsPartial =
    countsSource === "session"
      ? page.runSourceTruncated
      : countsSource === "persisted" && currentPipeline?.lastRunTruncated === true;

  // HEL-1809: the header is memoised, so every prop it takes must keep its identity across an edit that does not change it.
  // The handlers close over fresh page state through `useLatestCallback`; `run` and `draft` are rebuilt only when a field changes.
  const onSave = useLatestCallback(() => void page.handleSave());
  const onEditSchedule = useLatestCallback(() => page.setScheduleOpen(true));
  const onOpenShare = useLatestCallback(() => page.setShareOpen(true));
  const onDryRun = useLatestCallback(() => void page.handleDryRun());
  const onRun = useLatestCallback(() => void page.handleRunPipeline());
  const onRemoveRoot = useLatestCallback((rootId: string) => void page.handleRemoveRoot(rootId));
  const onSaveAndRun = useLatestCallback(() => void page.draftSave.saveAndRun());
  const onlyRootSourceId = roots.length === 1 ? page.sourceByRootId[roots[0].id]?.id : undefined;
  const onEditOnlySource = useLatestCallback(() => {
    if (onlyRootSourceId !== undefined) page.handleEditSource(onlyRootSourceId);
  });
  const { sseData, runStatus, runError, runIsDry, runRowCount } = page;
  const headerRun = useMemo(
    () => ({
      sseStatus: sseData.status,
      sseRowCount: sseData.rowCount,
      sseErrorLog: sseData.errorLog,
      sseStale: sseData.stale,
      runStatus,
      runError,
      runIsDry,
      runRowCount,
    }),
    [
      sseData.status,
      sseData.rowCount,
      sseData.errorLog,
      sseData.stale,
      runStatus,
      runError,
      runIsDry,
      runRowCount,
    ],
  );
  const { hasDraft } = page.draft;
  const { saving, discardDraft } = page.draftSave;
  const onDiscard = useCallback(() => void discardDraft(), [discardDraft]);
  const headerDraft = useMemo(
    () => ({ hasDraft, saving, onDiscard, onSaveAndRun }),
    [hasDraft, saving, onDiscard, onSaveAndRun],
  );

  if (currentPipeline === null) return null;

  // HEL-861/HEL-873: the live run's truncation notice wins; otherwise the persisted latest run's.
  const persistedNotice = page.runs[0]?.truncation?.notice ?? null;
  const showLive = page.runSourceTruncated && page.runTruncationNotice;
  const showPersisted = !showLive && currentPipeline.lastRunTruncated === true && persistedNotice;
  const truncationNotice = showLive
    ? page.runTruncationNotice
    : showPersisted
      ? persistedNotice
      : null;

  function handleRemoveStep(stepId: string) {
    // Removing the selected step selects its predecessor (design.md D6) before the step goes away.
    if (stepId === selectedStepId)
      selectStep(selectAfterRemoval(laneGraph, stepId, firstRootId) ?? null);
    page.handleRemoveStep(stepId);
  }

  function handleToggleEnabled(stepId: string, enabled: boolean) {
    // The enable flip changes what a preview returns, so the table waits on it too (design.md D8).
    tracker.register(Promise.resolve(page.handleToggleStepEnabled(stepId, enabled)));
  }

  return (
    <StepSaveContext.Provider value={contextValue}>
      <div className="pipeline-detail-page pipeline-detail-page--spine">
        <PipelineSpineHeader
          pipelineName={page.pipelineName}
          outputName={outputName}
          setOutputName={page.setOutputName}
          editingName={editingOutputName}
          setEditingName={page.setEditingOutputName}
          isDirty={page.isDirty}
          updateError={page.updateError}
          updateStatus={page.updateStatus}
          isConfirmingCancel={page.isConfirmingCancel}
          onSave={onSave}
          onCancel={page.handleCancel}
          onConfirmDiscard={page.confirmCancelDiscard}
          onDismissConfirm={page.dismissCancelConfirm}
          run={headerRun}
          lastRunAt={currentPipeline.lastRunAt}
          lastRunRowCount={currentPipeline.lastRunRowCount}
          lastRunStatus={currentPipeline.lastRunStatus}
          lastRunTruncated={currentPipeline.lastRunTruncated ?? null}
          schedule={page.pipelineSchedule}
          onEditSchedule={onEditSchedule}
          onToggleScheduleEnabled={page.handleToggleScheduleEnabled}
          onOpenHistory={page.openRunHistory}
          isOwner={page.isOwner}
          onOpenShare={onOpenShare}
          onEditOnlySource={onlyRootSourceId !== undefined ? onEditOnlySource : null}
          onDryRun={onDryRun}
          onRun={onRun}
          runRole={page.runRole}
          canEdit={page.canEdit}
          draft={headerDraft}
        />
        <div className="spine-notice-slot">
          <PipelineDraftNotices page={page} />
        </div>
        <div className="spine-strip-slot">
          <SpineStatusStrip
            costVerdict={page.costVerdict}
            onRunToUpdate={page.handleRunToUpdate}
            canRun={canRunFromUi(page.runRole)}
            truncationNotice={truncationNotice}
          />
        </div>

        <div
          className="spine-body"
          ref={bodyRef}
          data-live-layout={threeColumns ? "column" : "disclosure"}
        >
          <aside id={SPINE_PANE_ID} className="spine-body__spine" aria-label="Steps and outputs">
            {stepsLoading ? (
              <PipelineRiverSkeleton ariaLabel="Loading steps" />
            ) : stepsFailed ? (
              <PageStatus
                status="failed"
                size="section"
                message={STEPS_LOAD_ERROR}
                onRetry={page.retryStepsLoad}
              />
            ) : (
              <PipelineSpine
                actions={actions}
                steps={steps}
                laneGraph={laneGraph}
                roots={roots}
                pipelineId={pipelineId}
                sourceByRootId={page.sourceByRootId}
                outputs={page.draftOutputs}
                selectedStepId={selectedStepId}
                stepCount={steps.length}
                rowCountFor={(stepId) => stepRowCount(stepId, runStepRowCounts, persistedCounts)}
                draftFor={presentation.draftFor}
                draftCountsOverSample={presentation.draftCountsOverSample}
                structuralBlockedReason={presentation.structuralBlockedReason}
                outputBlockedReason={page.draftOutputBlockReason}
                editedOutputIds={page.draftOutputEditedIds}
                countsPartial={countsPartial}
                getAnalyzeValidationError={page.getAnalyzeValidationError}
                getAnalyzeWarnings={page.getAnalyzeWarnings}
                stepSaveErrors={stepSaveErrors}
                creatingStepIds={page.creatingStepIds}
                onSelectStep={selectStep}
                onEditSource={page.handleEditSource}
                onRemoveRoot={onRemoveRoot}
                onAddOutput={page.handleAddOutput}
                onOpenOutput={page.handleOpenOutput}
                onOpenOutputHistory={page.handleOpenOutputHistory}
                canEdit={page.canEdit}
              />
            )}
          </aside>
          <SpineStepsHandle store={paneSizes} />

          <section
            className="spine-body__main"
            aria-label={copyFor(VIEWER_COPY.editorRegionLabel, page.canEdit)}
          >
            {selectedStep ? (
              <>
                <div id={EDITOR_PANE_ID} className="spine-body__editor">
                  <StepCardFocused
                    key={stepRenderKey(selectedStep)}
                    step={selectedStep}
                    allSteps={steps}
                    isOwner={page.isOwner}
                    stepNumber={selectedIndex + 1}
                    onRemove={handleRemoveStep}
                    analyzeColumns={
                      selectedDraftSchema?.map((f) => f.name) ??
                      page.getAnalyzeColumns(selectedStep.id)
                    }
                    analyzeSchema={selectedDraftSchema ?? page.getAnalyzeSchema(selectedStep.id)}
                    validationError={page.getAnalyzeValidationError(selectedStep.id)}
                    warnings={page.getAnalyzeWarnings(selectedStep.id)}
                    onConfigChange={page.handleStepConfigChange}
                    onToggleEnabled={handleToggleEnabled}
                    onDuplicate={page.handleDuplicateStep}
                    isDuplicating={page.duplicatingStepIds.has(selectedStep.id)}
                    estimatedRows={page.estimatedRows}
                    draftError={page.draftCreateErrors[selectedStep.id]}
                    isCreating={page.creatingStepIds.has(selectedStep.id)}
                    savedError={stepSaveErrors[selectedStep.id]}
                    structuralBlockedReason={presentation.structuralBlockedReason}
                    draftPreviewError={presentation.previewErrorFor(selectedStep.id)}
                    readOnly={!page.canEdit}
                  />
                </div>
                <EditorSplitHandle store={paneSizes} />
                <StepPreviewTable
                  key={selectedStep.id}
                  pipelineId={pipelineId}
                  step={selectedStep}
                  stepNumber={selectedIndex + 1}
                  stepIndex={selectedIndex}
                  enabledBits={enabledBits}
                  analyzeSchema={page.getAnalyzeSchema(selectedStep.id)}
                  analyzeOutputSchema={page.getAnalyzeOutputSchema(selectedStep.id)}
                  hasOwnAnalyze={page.hasOwnAnalyzeEntry(selectedStep.id)}
                  isCreating={page.creatingStepIds.has(selectedStep.id)}
                  dedupe={dedupe}
                  beforeFetch={tracker.whenIdle}
                  draft={presentation.previewDraftFor(selectedStep.id)}
                />
              </>
            ) : (
              stepsLoaded && (
                <div className="spine-body__placeholder">
                  <EmptyState
                    variant="main"
                    icon={<GitBranch />}
                    title={
                      steps.length === 0
                        ? copyFor(VIEWER_COPY.editorEmptyTitle, page.canEdit)
                        : "Select a step"
                    }
                    description={
                      steps.length === 0
                        ? copyFor(VIEWER_COPY.editorEmptyDescription, page.canEdit)
                        : copyFor(VIEWER_COPY.editorPickDescription, page.canEdit)
                    }
                  />
                </div>
              )
            )}
          </section>

          <SpineOutputSlot
            store={paneSizes}
            threeColumns={threeColumns}
            open={outputOpen}
            page={page}
            presentation={presentation}
            selectedStepId={selectedStepId}
            pick={outputPick}
            onPick={setOutputPick}
            onToggle={toggleOutput}
          />
        </div>
        {actions.dialogs}
      </div>
    </StepSaveContext.Provider>
  );
}
