import type { ThunkDispatch, UnknownAction } from "@reduxjs/toolkit";

import type { RootState } from "../../../store/store";
import { fetchOutputs, refreshAllOutputs } from "../../pipelines/state/outputsSlice";
import { pipelineDefinitionChangedOutside } from "../../pipelines/state/pipelinesSlice";
import {
  fetchPipelineById,
  fetchPipelineSteps,
  refreshPipelineList,
} from "../../pipelines/state/pipelinesThunks";
import { recordAllOutputSettingsChangedNow } from "../../panels/state/localOutputSettings";
import { refreshHeldOutputs } from "../../panels/state/outputFreshness";
import { notifyEditsApplied } from "./editsApplied";
import { fetchSources } from "../../sources/state/sourcesSlice";

// HEL-2043 (evaluation-4): the ONE place that decides which cached lists a patch set's edits made stale, used by an apply
// (the outcome listener, which does not hold the edits and so passes "all") and by an undo (which holds them). A pipeline,
// a step or an Output edit changes the pipeline list and the pipeline page the app holds (its summary, steps and Outputs);
// a data source edit, and a pipeline create or delete (its inline sources), change the source list. `fetchPipelines` is NOT
// used: it skips once the list is loaded.

export interface EditLike {
  target: { kind: string };
  op: string;
}

type Dispatch = ThunkDispatch<RootState, unknown, UnknownAction>;

const isPipelineKind = (kind: string) =>
  kind === "pipeline" || kind === "pipelineStep" || kind === "output";

export function refreshListsForEdits(
  edits: readonly EditLike[] | "all",
  dispatch: Dispatch,
  getState: () => RootState,
): void {
  const some = (test: (edit: EditLike) => boolean) => edits === "all" || edits.some(test);
  // HEL-2172 D4.4: an outcome that does not say which Outputs it changed (an apply the outcome listener sees, with no edits) or
  // an Output edit: what any stored or held copy captured before now says about an Output's settings may be old.
  if (some((e) => e.target.kind === "output")) recordAllOutputSettingsChangedNow();
  // HEL-2043 (skeptic-final-2 CR1): what a dashboard panel holds about its Output (its config, and the pipeline and source names its
  // provenance shows) is stale too, so drop it and re-read it. A data source edit counts: its name is part of that provenance.
  if (some((e) => isPipelineKind(e.target.kind) || e.target.kind === "dataSource")) {
    refreshHeldOutputs();
    // HEL-2043 (skeptic-final-3 CR1): the workspace's all-Outputs list (a dashboard card names Outputs from it, the palette searches
    // it) is read again only when something loaded it or is loading it; it keeps its list on screen meanwhile.
    if (getState().outputs.allStatus !== "idle") void dispatch(refreshAllOutputs());
  }
  if (some((e) => isPipelineKind(e.target.kind))) {
    void dispatch(refreshPipelineList());
    // The pipeline page the app already holds (opened earlier, or still open under the Undo toast).
    const open = getState().pipelines.currentPipeline?.id;
    if (open) {
      void dispatch(fetchPipelineById(open));
      void dispatch(fetchPipelineSteps(open));
      void dispatch(fetchOutputs({ pipelineId: open }));
      // The open page keeps its own copy of the steps: it reads the saved definition and adopts it, or flags its draft.
      dispatch(pipelineDefinitionChangedOutside(open));
    }
  }
  if (
    some(
      (e) => e.target.kind === "dataSource" || (e.target.kind === "pipeline" && e.op !== "update"),
    )
  ) {
    void dispatch(fetchSources());
  }
  // Mounted screens with a copy of their own (Home) read again, now that the held Output data above was dropped.
  notifyEditsApplied();
}
