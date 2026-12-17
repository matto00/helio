import { useEffect, useRef } from "react";
import type { Dispatch, SetStateAction } from "react";

import { useAppSelector, type useAppDispatch } from "../../../hooks/reduxHooks";
import type { useToast } from "../../toasts/hooks/useToast";
import type { PipelineRoot } from "../types/pipelineStep";
import type { PipelineDraft } from "./usePipelineDraft";
import type { PipelineEditorState } from "./usePipelineEditorState";
import { usePipelineDraftSave } from "./usePipelineDraftSave";
import { usePipelineRunAndSaveActions } from "./usePipelineRunAndSaveActions";
import { canRunFromUi, type PipelineRunRole } from "./usePipelineRunRole";

/**
 * Run, save, cancel and Save & run wiring (HEL-1704 split of `usePipelineDetailPage`). `navigate` is passed in, not read
 * here, so the page's `useNavigate` keeps its place among the effect-bearing hooks.
 */
export function usePipelineDetailSaveWiring({
  id,
  dispatch,
  navigate,
  pushToast,
  editor,
  draft,
  roots,
  draftSaveInFlightRef,
  setOutputPickRemap,
  refreshRunHistoryAfterRun,
  outputName,
  isDirty,
  setIsConfirmingCancel,
  runRole,
  canEdit,
}: {
  id: string | undefined;
  dispatch: ReturnType<typeof useAppDispatch>;
  navigate: Parameters<typeof usePipelineRunAndSaveActions>[0]["navigate"];
  pushToast: ReturnType<typeof useToast>["push"];
  editor: PipelineEditorState;
  draft: PipelineDraft;
  roots: PipelineRoot[];
  draftSaveInFlightRef: Parameters<typeof usePipelineDraftSave>[0]["draftSaveInFlightRef"];
  setOutputPickRemap: Parameters<typeof usePipelineDraftSave>[0]["setOutputPickRemap"];
  refreshRunHistoryAfterRun: () => void;
  outputName: string;
  isDirty: boolean;
  setIsConfirmingCancel: Dispatch<SetStateAction<boolean>>;
  runRole: PipelineRunRole;
  canEdit: boolean;
}) {
  const { stepsRef, setSteps, allOutputsRef, setSseActive } = editor;
  const {
    handleRunPipeline,
    handleDryRun,
    handleRunToUpdate,
    handleSave,
    handleCancel,
    confirmCancelDiscard,
    dismissCancelConfirm,
    refreshVisibleOutputPreviews,
  } = usePipelineRunAndSaveActions({
    id,
    dispatch,
    navigate,
    setSseActive,
    allOutputsRef,
    refreshRunHistoryAfterRun,
    outputName,
    isDirty,
    setIsConfirmingCancel,
    runRole,
    canEdit,
  });

  // One source of truth for "loaded" (D15): this page's own fetch, the same status the draft judges Output ops by.
  const outputsLoaded = draft.outputsStatus === "loaded";
  const draftSave = usePipelineDraftSave({
    id,
    dispatch,
    pushToast,
    draft,
    stepsRef,
    setSteps,
    roots,
    allOutputsRef,
    draftSaveInFlightRef,
    setOutputPickRemap,
    outputsLoaded,
    setSseActive,
    refreshRunHistoryAfterRun,
    refreshVisibleOutputPreviews,
    runRole,
    onRunNow: canRunFromUi(runRole) ? () => void handleRunPipeline() : undefined,
  });

  // HEL-2043 (evaluation-5): an assistant apply or Undo changed this pipeline while the page is open. Only a change that
  // arrives AFTER the page mounted counts: a page opened later reads the pipeline fresh anyway.
  const outside = useAppSelector((state) => state.pipelines.definitionChangedOutside);
  const seenSeq = useRef(outside.seq);
  const { syncWithSaved } = draftSave;
  useEffect(() => {
    if (outside.seq === seenSeq.current) return;
    seenSeq.current = outside.seq;
    if (id && outside.pipelineId === id) void syncWithSaved();
  }, [outside, id, syncWithSaved]);

  return {
    handleRunPipeline,
    handleDryRun,
    handleRunToUpdate,
    handleSave,
    handleCancel,
    confirmCancelDiscard,
    dismissCancelConfirm,
    draftSave,
  };
}
