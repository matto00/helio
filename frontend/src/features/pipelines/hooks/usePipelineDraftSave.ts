import { useCallback, useEffect, useLayoutEffect, useRef, useState } from "react";
import type { Dispatch, MutableRefObject, SetStateAction } from "react";

import type { useAppDispatch } from "../../../hooks/reduxHooks";
import { getSessionEpoch } from "../../../shared/session/sessionEpoch";
import { extractErrorMessage } from "../../../services/extractErrorMessage";
import type { useToast } from "../../toasts/hooks/useToast";
import { getPipelineWithDefinition, saveDraft } from "../services/draftSaveService";
import { draftSaveRunPending, draftSaveRunSettled } from "../state/pipelinesSlice";
import type { DraftCascadeConfirmation } from "../types/draftSave";
import type { Output } from "../types/output";
import type { PipelineRoot } from "../types/pipelineStep";
import type { Step } from "../types/step";
import { buildDraftSaveRequest, noticeForSaveError } from "./draftSaveRequest";
import { hasDraft as overlayHasDraft, overlayHasOutputChange } from "../state/pipelineDraft";
import { definitionMatchesBase } from "../state/pipelineDraftCompare";
import { pipelineStepToStep } from "../state/stepNarrowing";
import type { DraftCascadePrompt, DraftNotice } from "./draftSaveRequest";
import type { PipelineDraft } from "./usePipelineDraft";
import { usePipelineDraftAdopt } from "./usePipelineDraftAdopt";
import { usePipelineDraftSettle } from "./usePipelineDraftSettle";
import { usePipelineDraftUndo } from "./usePipelineDraftUndo";
import type { PipelineRunRole } from "./usePipelineRunRole";

export type { DraftCascadePrompt, DraftNotice };

type SaveArgs = {
  id: string | undefined;
  dispatch: ReturnType<typeof useAppDispatch>;
  pushToast: ReturnType<typeof useToast>["push"];
  draft: PipelineDraft;
  stepsRef: MutableRefObject<Step[]>;
  setSteps: Dispatch<SetStateAction<Step[]>>;
  roots: PipelineRoot[];
  allOutputsRef: MutableRefObject<Output[]>;
  /** Shared with the run stream: true while a Save & run is posted and its response is not yet processed. */
  draftSaveInFlightRef: MutableRefObject<boolean>;
  setOutputPickRemap: Dispatch<SetStateAction<ReadonlyMap<string, string>>>;
  outputsLoaded: boolean;
  setSseActive: Dispatch<SetStateAction<boolean>>;
  refreshRunHistoryAfterRun: () => void;
  refreshVisibleOutputPreviews: (pipelineId: string, outputIds?: readonly string[]) => void;
  onRunNow?: () => void;
  /** HEL-1661: a viewer cannot run, so Save & run and its cascade confirmation return early for one. Required (HEL-1839): a caller must say who it is. */
  runRole: PipelineRunRole;
};

/**
 * HEL-1631 (design.md D9-D12): Save & run and its outcomes. Reads the saved definition once, checks the draft's base against
 * it, posts ONE `draft/save` with `runAfterSave: "run"`, then settles: the saved definition replaces the base, the overlay is
 * cleared, and the toast offers Undo. A stale base offers only a reload (owner ruling `reload-only`: there is no overwrite
 * path anywhere here); a 422 asks for cascade confirmation; a refused run is explained after the save, never as a failure.
 * HEL-1704: the request building and error mapping live in `draftSaveRequest`, adopt/undo/settle in their own hooks.
 */
export function usePipelineDraftSave({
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
  onRunNow,
  runRole,
}: SaveArgs) {
  const [saving, setSaving] = useState(false);
  const [notice, setNotice] = useState<DraftNotice | null>(null);
  const [cascade, setCascade] = useState<DraftCascadePrompt | null>(null);
  const mountedRef = useRef(true);
  // HEL-2043 (cycle 7): the notice as of the last commit, so Discard can tell whether the page already shows the stale notice.
  const noticeRef = useRef(notice);
  useLayoutEffect(() => {
    noticeRef.current = notice;
  }, [notice]);
  // An assistant change that landed while a save was in flight is read when that save settles (design.md D8).
  const syncAfterSaveRef = useRef(false);
  const syncWithSavedRef = useRef<() => Promise<void>>(() => Promise.resolve());
  // What the Undo hook calls when an undo that followed a stale Discard fails: the page then re-reads the saved pipeline.
  const resyncRef = useRef<() => Promise<void>>(() => Promise.resolve());
  useEffect(() => {
    mountedRef.current = true;
    return () => {
      mountedRef.current = false;
    };
  }, []);

  const { droppedCount, clearDropped } = draft;
  useEffect(() => {
    if (droppedCount === 0) return;
    setNotice({ kind: "dropped", count: droppedCount });
    clearDropped();
  }, [droppedCount, clearDropped]);

  const adoptDefinition = usePipelineDraftAdopt({ dispatch, stepsRef, setSteps });
  const { savedToastRef, dismissSavedToast, requestUndo, confirmUndoWithDraft } =
    usePipelineDraftUndo({
      id,
      dispatch,
      draft,
      pushToast,
      mountedRef,
      setNotice,
      adoptDefinition,
      resyncRef,
    });
  const settleSaved = usePipelineDraftSettle({
    draft,
    dispatch,
    pushToast,
    adoptDefinition,
    allOutputsRef,
    setOutputPickRemap,
    dismissSavedToast,
    savedToastRef,
    requestUndo,
    setCascade,
    setNotice,
    setSseActive,
    refreshRunHistoryAfterRun,
    refreshVisibleOutputPreviews,
    onRunNow,
  });

  const post = useCallback(
    async (confirm: DraftCascadeConfirmation | undefined) => {
      if (!id || draftSaveInFlightRef.current) return;
      // A draft restored over a pipeline that changed while it was away is never saved over it: reload first.
      if (draft.staleRestoredRef.current) {
        setNotice({ kind: "stale" });
        return;
      }
      // Output ops are never judged against an Output list this page has not loaded (D15): refuse, and say why.
      if (!outputsLoaded && overlayHasOutputChange(draft.overlayRef.current)) {
        setNotice({
          kind: "error",
          message: "Outputs could not be loaded; reload to save this draft",
          subject: null,
        });
        return;
      }
      draftSaveInFlightRef.current = true;
      setSaving(true);
      setNotice(null);
      let posted = false;
      // HEL-1798: nothing below dispatches, requests or adopts once the session that started this save has ended.
      const startEpoch = getSessionEpoch();
      try {
        const summary = await getPipelineWithDefinition(id);
        const built = buildDraftSaveRequest({
          summary,
          persistedSteps: stepsRef.current.filter((s) => !/^step-\d+$/.test(s.id)),
          baseOutputs: outputsLoaded ? allOutputsRef.current : null,
          overlay: draft.overlayRef.current,
          roots,
          confirm,
        });
        if (built.kind === "unreadable") {
          setNotice({
            kind: "error",
            message: "The saved pipeline could not be read.",
            subject: null,
          });
          return;
        }
        if (built.kind === "stale") {
          setNotice({ kind: "stale" });
          return;
        }
        if (built.kind === "dropped") {
          setNotice({ kind: "dropped", count: built.count });
          return;
        }
        if (getSessionEpoch() !== startEpoch) return;
        dispatch(draftSaveRunPending({ pipelineId: id }));
        setSseActive(true);
        posted = true;
        const response = await saveDraft(id, built.request);
        if (!mountedRef.current) return;
        posted = false;
        if (getSessionEpoch() !== startEpoch) return;
        settleSaved(id, response);
      } catch (err: unknown) {
        if (posted) {
          if (getSessionEpoch() === startEpoch)
            dispatch(draftSaveRunSettled({ pipelineId: id, outcome: "failed" }));
          setSseActive(false);
        }
        if (!mountedRef.current) return;
        const mapped = noticeForSaveError(err, {
          steps: stepsRef.current,
          outputs: allOutputsRef.current,
          draftSteps: draft.draftSteps,
          draftOutputs: draft.draftOutputs,
          roots,
        });
        if ("cascade" in mapped) setCascade(mapped.cascade);
        else setNotice(mapped.notice);
      } finally {
        draftSaveInFlightRef.current = false;
        if (mountedRef.current) setSaving(false);
        if (syncAfterSaveRef.current) {
          syncAfterSaveRef.current = false;
          if (mountedRef.current) void syncWithSavedRef.current();
        }
      }
    },
    [
      id,
      allOutputsRef,
      dispatch,
      draft,
      draftSaveInFlightRef,
      outputsLoaded,
      roots,
      setSseActive,
      settleSaved,
      stepsRef,
    ],
  );

  const saveAndRun = useCallback(
    () => (runRole === "viewer" ? Promise.resolve() : post(undefined)),
    [post, runRole],
  );

  const confirmCascade = useCallback(() => {
    if (!cascade || runRole === "viewer") return Promise.resolve();
    const { impact } = cascade;
    setCascade(null);
    return post({
      stepIds: impact.stepIds,
      outputIds: impact.outputIds,
      panelIds: impact.panelIds,
      alertRuleIds: impact.alertRuleIds,
      rootIds: impact.rootIds,
    });
  }, [cascade, post, runRole]);

  const cancelCascade = useCallback(() => setCascade(null), []);

  /** "Reload the saved pipeline": the saved definition becomes the base, the draft is kept as a diff over it. */
  const reload = useCallback(async () => {
    if (!id) return;
    const startEpoch = getSessionEpoch();
    try {
      const summary = await getPipelineWithDefinition(id);
      if (!mountedRef.current || !summary.definition || getSessionEpoch() !== startEpoch) return;
      const definition = summary.definition;
      const next = adoptDefinition(id, { ...definition, roots: summary.roots });
      const dropped = draft.rebase(next, outputsLoaded ? definition.outputs : null, summary.roots);
      setNotice(dropped > 0 ? { kind: "dropped", count: dropped } : null);
    } catch (err: unknown) {
      setNotice({
        kind: "error",
        message: extractErrorMessage(err, "The saved pipeline could not be reloaded."),
        subject: null,
      });
    }
  }, [id, adoptDefinition, draft, outputsLoaded]);

  /** Reads the saved definition and says whether it differs from what the page shows; `null` when the read cannot be used (a
   *  failed read, an unmounted page, another session). */
  const readSavedChange = useCallback(async () => {
    if (!id) return null;
    const startEpoch = getSessionEpoch();
    try {
      const summary = await getPipelineWithDefinition(id);
      const definition = summary.definition;
      if (!mountedRef.current || !definition || getSessionEpoch() !== startEpoch) return null;
      const unchanged = definitionMatchesBase(
        { steps: definition.steps.map(pipelineStepToStep), outputs: definition.outputs },
        stepsRef.current.filter((s) => !/^step-\d+$/.test(s.id)),
        outputsLoaded ? allOutputsRef.current : null,
      );
      return { definition, roots: summary.roots, unchanged };
    } catch {
      return null;
    }
  }, [id, stepsRef, allOutputsRef, outputsLoaded]);

  /** HEL-2043 (evaluation-5): the saved pipeline may have changed outside this page (an assistant apply or Undo while it is
   *  open). Reads the saved definition; when it is what the page already shows (its own save, an edit that changed nothing)
   *  nothing happens. With no draft the page adopts it (the changed steps re-run analyze); with a draft open the draft is
   *  kept and flagged stale, which shows the existing "changed since you started editing" notice. A change that lands while a
   *  save is in flight is read when that save settles (cycle 7), whether it succeeded or was refused. */
  const syncWithSaved = useCallback(async () => {
    if (!id) return;
    if (draftSaveInFlightRef.current) {
      syncAfterSaveRef.current = true;
      return;
    }
    const read = await readSavedChange();
    if (read === null || read.unchanged) return;
    if (draftSaveInFlightRef.current) {
      syncAfterSaveRef.current = true;
      return;
    }
    if (overlayHasDraft(draft.overlayRef.current)) draft.markStale();
    else {
      adoptDefinition(id, { ...read.definition, roots: read.roots });
      setNotice((prev) => (prev?.kind === "stale" ? null : prev));
    }
  }, [id, draft, draftSaveInFlightRef, readSavedChange, adoptDefinition]);
  useLayoutEffect(() => {
    syncWithSavedRef.current = syncWithSaved;
  }, [syncWithSaved]);

  /** HEL-2043 (cycle 7): re-reads the saved pipeline after a Discard (or a failed undo) that followed a stale draft, so the page
   *  never keeps the steps the draft was made from. Its own overlay check: `overlayRef` still holds the discarded overlay
   *  until the layout effect runs, so it is read only after the read has returned. */
  const resyncAfterStale = useCallback(async (): Promise<"settled" | "stale" | "unread"> => {
    if (!id) return "unread";
    const read = await readSavedChange();
    if (read === null) return "unread";
    if (overlayHasDraft(draft.overlayRef.current)) {
      // The reader started a new edit while the read was out: it is kept, over the steps it was made from.
      if (!read.unchanged) {
        draft.markStale();
        return "stale";
      }
      return "settled";
    }
    if (!read.unchanged) adoptDefinition(id, { ...read.definition, roots: read.roots });
    return "settled";
  }, [id, draft, readSavedChange, adoptDefinition]);
  useLayoutEffect(() => {
    resyncRef.current = async () => void (await resyncAfterStale());
  }, [resyncAfterStale]);

  /** Discard on every surface. A normal draft is dropped with no request; a draft the saved pipeline moved away from (an
   *  assistant apply, another client) is dropped and the saved pipeline is read, so the page shows it, not the old steps. */
  const discardNow = useCallback(async () => {
    const wasStale = draft.staleRestoredRef.current || noticeRef.current?.kind === "stale";
    draft.discard();
    if (!wasStale) return;
    setNotice({ kind: "stale" });
    if (draftSaveInFlightRef.current) {
      syncAfterSaveRef.current = true;
      return;
    }
    if ((await resyncAfterStale()) === "settled") setNotice(null);
  }, [draft, draftSaveInFlightRef, resyncAfterStale]);
  // One identity for the page's life (HEL-1809): the header memoises on it, and `draft` changes on every edit.
  const discardNowRef = useRef(discardNow);
  useLayoutEffect(() => {
    discardNowRef.current = discardNow;
  }, [discardNow]);
  const discardDraft = useCallback(() => discardNowRef.current(), []);

  const dismissNotice = useCallback(() => setNotice(null), []);

  return {
    saving,
    notice: notice === null && draft.staleRestored ? ({ kind: "stale" } as DraftNotice) : notice,
    cascade,
    saveAndRun,
    confirmCascade,
    cancelCascade,
    reload,
    syncWithSaved,
    discardDraft,
    dismissNotice,
    confirmUndoWithDraft,
  };
}

export type PipelineDraftSave = ReturnType<typeof usePipelineDraftSave>;
