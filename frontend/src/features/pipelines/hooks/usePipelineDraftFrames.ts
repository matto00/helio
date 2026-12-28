import { useMemo } from "react";

import { useAppSelector } from "../../../hooks/reduxHooks";
import type { DataSource } from "../../sources/types/dataSource";
import { selectRootFrames, selectSourceFrames } from "../../sources/state/sourceSamplesSlice";
import { evaluatePipeline, type Frame } from "../evaluator";
import {
  createIncrementalWalker,
  schemaFromFrame,
  secondarySourceIds,
  serverResolvedStepIds,
  toStepDefinitions,
} from "../state/draftEvaluation";
import { createColumnOrderResolver } from "../state/draftColumnOrder";
import { createInputOrderer, type InputOrderer } from "../state/inputFrameOrder";
import { buildDraftPreviewRequest } from "../state/draftPreviewRequest";
import { createViewTracker, type DraftStepView } from "../state/draftStepView";
import { useBilledSourceIds } from "../state/billedSources";
import type { NodeSample } from "../state/nodeSample";
import type { PipelineRoot, RootSourceSchema, SchemaField } from "../types/pipelineStep";
import type { Step } from "../types/step";
import { NO_NODE_SAMPLES, useBilledNodeSamples } from "./useBilledNodeSamples";
import { useBilledTransportDefs } from "./useBilledTransportDefs";
import { useDraftPreviewTransport } from "./useDraftPreviewTransport";

/** What a draft remembers between renders: the last good frame per step and the walker's reuse state. Owned by the page
 *  hook, so a desktop/phone layout swap does not drop them. */
export interface DraftFrameMemory {
  walker: ReturnType<typeof createIncrementalWalker>;
  tracker: ReturnType<typeof createViewTracker>;
  /** HEL-1732: re-keys the sample frames into the declared column order and keeps their identity while that order holds. */
  orderer: InputOrderer;
}

export function createDraftFrameMemory(): DraftFrameMemory {
  return {
    walker: createIncrementalWalker(),
    tracker: createViewTracker(),
    orderer: createInputOrderer(),
  };
}

export interface DraftFrames {
  /** Every step's displayed view; `null` while no draft exists and no source is billed per read (nothing displayed changes
   *  from the saved pipeline). Without a draft only a billed step's view is shown (HEL-2288). */
  views: ReadonlyMap<string, DraftStepView> | null;
  /** HEL-2288: the sample state of every billed node (step ids and root ids). */
  billed: ReadonlyMap<string, NodeSample>;
  /** The saved pipeline's per-step count over the SAME sample, for the "saved -> draft" display. */
  baseCounts: ReadonlyMap<string, number> | null;
  /** A root's sample is the first 1,000 rows of a larger source: the counts are over the sample. */
  sampleTruncated: boolean;
  /** The saved pipeline's frame per step over the same sample: what a first edit is compared with for the changed-row flash. */
  baseRows: ReadonlyMap<string, Frame> | null;
  /** Each root's sample frame, by pipeline root id: the rows an Output bound to a root renders (HEL-1632). */
  rootRows: ReadonlyMap<string, Frame>;
  /** Some step is waiting on the server. */
  pending: boolean;
  /** The columns (with types) a step receives as input in the draft, when its parent has a current frame; `null` falls back to
   *  the last analyze result (design.md D5). `saved` is that analyze result's input schema, which supplies the types. */
  inputSchemaOf: (step: Step, saved: readonly SchemaField[]) => SchemaField[] | null;
  /** HEL-1732: the column order the "Rows after step N" grid shows for a step (see `draftColumnOrder`); `undefined` when the step
   *  displays no rows. */
  columnOrderOf: (stepId: string) => string[] | undefined;
}

const NO_SOURCE_SCHEMAS: readonly RootSourceSchema[] = [];
const NO_SOURCES: DataSource[] = [];
const NO_NAMES = (): undefined => undefined;

const NONE: DraftFrames = {
  views: null,
  billed: NO_NODE_SAMPLES,
  baseCounts: null,
  baseRows: null,
  rootRows: new Map(),
  sampleTruncated: false,
  pending: false,
  inputSchemaOf: () => null,
  columnOrderOf: () => undefined,
};

/**
 * HEL-1631 (design.md D3/D4): the draft's per-step frames. The client evaluator walks the saved steps (the "saved" side of a
 * count) and the draft steps (the "draft" side) over the cached source samples; a step the client cannot evaluate goes through
 * the HEL-1630 transport. Called by the layout (desktop or phone), which knows the focused step; the draft itself lives on the
 * page hook. With no draft the draft side is not walked and nothing is requested; the saved side is walked only when the pipeline has an
 * Output (`needBase`), so the live Output column (HEL-1632) has rows to show and a first edit does not pay for it.
 */
export function usePipelineDraftFrames({
  pipelineId,
  roots,
  savedRoots = roots,
  baseSteps,
  draftSteps,
  hasDraft,
  needBase = false,
  focusStepId,
  outputNodeStepIds,
  memory,
  sourceSchemas = NO_SOURCE_SCHEMAS,
  savedOutputNames = NO_NAMES,
  canEdit = false,
}: {
  pipelineId: string;
  roots: PipelineRoot[];
  /** HEL-1734: the pipeline's stored roots, which the SAVED steps name; `roots` are the draft's (a source added or removed there).
   *  The saved side of a count is walked over the saved roots' samples. */
  savedRoots?: PipelineRoot[];
  baseSteps: Step[];
  draftSteps: Step[];
  hasDraft: boolean;
  /** Walk the saved steps even without a draft (the pipeline has an Output to render). */
  needBase?: boolean;
  focusStepId: string | null;
  /** HEL-1705: the displayed Output's node. Its rows ride on the same draft-preview request as the focused step's, so an
   *  Output that is not selected stays current without another request. Keep the array's identity stable while the ids are. */
  outputNodeStepIds?: readonly string[];
  memory: DraftFrameMemory;
  /** HEL-1732: the saved analyze's per-root source schemas (a root's declared column order, matched by exact root id). */
  sourceSchemas?: readonly RootSourceSchema[];
  /** HEL-1732: a step's output column names in the saved analyze. */
  savedOutputNames?: (stepId: string) => readonly string[] | undefined;
  /** HEL-2288: the caller may edit, so server-only steps of a billed node may be asked of `/draft-preview` without a draft. */
  canEdit?: boolean;
}): DraftFrames {
  const { walker, tracker, orderer } = memory;
  const billedIds = useBilledSourceIds(pipelineId);
  const billed = useBilledNodeSamples(pipelineId, roots, draftSteps);
  // HEL-2288 (design.md D5): a billed node is shown from the samples in the browser, with or without a draft.
  const evaluate = hasDraft || billed.size > 0;
  const rawRootFrames = useAppSelector((state) => selectRootFrames(state, roots));
  const rawSavedRootFrames = useAppSelector((state) => selectRootFrames(state, savedRoots));
  // A store without the sources slice (a hook-level test store) has no declared orders to offer.
  const sourceItems = useAppSelector(
    (state) => (state.sources as { items: DataSource[] } | undefined)?.items ?? NO_SOURCES,
  );
  // D1: a source's declared column order is the saved analyze's entry for the exact root id, else the sources list's inferred schema.
  const declared = useMemo(() => {
    const byRoot = new Map(sourceSchemas.map((s) => [s.rootId, s.sourceSchema.map((f) => f.name)]));
    // `inferredSchema` is part of every source payload; the guard tolerates a partial one (a source still being created).
    const bySource = new Map<string, string[]>();
    for (const s of sourceItems) {
      const names = (s.inferredSchema ?? []).map((f) => f.name);
      if (names.length > 0) bySource.set(s.id, names);
    }
    const sourceOfRoot = new Map([...savedRoots, ...roots].map((r) => [r.id, r.dataSourceId]));
    return {
      forRoot: (rootId: string) => {
        const exact = byRoot.get(rootId);
        if (exact !== undefined && exact.length > 0) return exact;
        const sourceId = sourceOfRoot.get(rootId);
        return sourceId === undefined ? undefined : bySource.get(sourceId);
      },
      forSource: (sourceId: string) => bySource.get(sourceId),
    };
  }, [sourceSchemas, sourceItems, roots, savedRoots]);
  const rootFrames = useMemo(
    () => orderer.rootFrames(rawRootFrames, declared.forRoot, "draft"),
    [orderer, rawRootFrames, declared],
  );
  const savedRootFrames = useMemo(
    () => orderer.rootFrames(rawSavedRootFrames, declared.forRoot, "saved"),
    [orderer, rawSavedRootFrames, declared],
  );
  const secondaryKey = useMemo(() => secondarySourceIds(draftSteps).join(","), [draftSteps]);
  const secondaryIds = useMemo(
    () => (secondaryKey === "" ? [] : secondaryKey.split(",")),
    [secondaryKey],
  );
  const rawSources = useAppSelector((state) => selectSourceFrames(state, secondaryIds));
  const sources = useMemo(
    () => orderer.sourceFrames(rawSources, declared.forSource, "draft"),
    [orderer, rawSources, declared],
  );
  const sampleLoading = useAppSelector((state) =>
    roots.some((r) => {
      // HEL-2288: nothing captures a billed source by itself, so no other node waits for it.
      if (billedIds.has(r.dataSourceId)) return false;
      const entry = state.sourceSamples.entries[r.dataSourceId];
      return entry === undefined || entry.status === "loading";
    }),
  );
  const sampleTruncated = useAppSelector((state) =>
    roots.some((r) => state.sourceSamples.entries[r.dataSourceId]?.sample?.truncated === true),
  );

  const walkBase = evaluate || needBase;
  const baseDefs = useMemo(
    () => (walkBase ? toStepDefinitions(baseSteps) : null),
    [baseSteps, walkBase],
  );
  const draftDefs = useMemo(
    () => (evaluate ? toStepDefinitions(draftSteps) : null),
    [draftSteps, evaluate],
  );
  const baseWalk = useMemo(
    () => (baseDefs === null ? null : evaluatePipeline(baseDefs, savedRootFrames, { sources })),
    [baseDefs, savedRootFrames, sources],
  );
  const draftWalk = useMemo(
    () => (draftDefs === null ? null : walker.walk(draftDefs, rootFrames, sources)),
    [walker, draftDefs, rootFrames, sources],
  );

  // Without a draft only a billed node's server-only steps are asked for, and only once it has its samples.
  const transportDefs = useBilledTransportDefs({
    defs: draftDefs,
    steps: draftSteps,
    billed,
    hasDraft,
    canEdit,
  });
  const built = useMemo(
    () =>
      transportDefs === null || draftWalk === null
        ? null
        : buildDraftPreviewRequest({
            defs: transportDefs,
            walk: draftWalk,
            rootFrames,
            sources,
            focusStepId,
            outputNodeStepIds,
          }),
    [transportDefs, draftWalk, rootFrames, sources, focusStepId, outputNodeStepIds],
  );
  const transport = useDraftPreviewTransport({
    pipelineId,
    enabled: transportDefs !== null,
    built,
    draft: hasDraft,
  });

  const sourceName = useMemo(() => {
    const names = new Map<string, string>(sourceItems.map((s) => [s.id, s.name]));
    for (const r of [...savedRoots, ...roots]) names.set(r.dataSourceId, r.dataSourceName);
    return (sourceId: string) => names.get(sourceId) ?? "The joined source";
  }, [sourceItems, roots, savedRoots]);

  const views = useMemo(() => {
    if (draftWalk === null) {
      tracker.reset();
      return null;
    }
    return tracker.derive(draftWalk, baseWalk, transport, sampleLoading, {
      hasDraft,
      billed,
      serverPreview: hasDraft || canEdit,
      sourceName,
    });
  }, [
    tracker,
    draftWalk,
    baseWalk,
    transport,
    sampleLoading,
    hasDraft,
    billed,
    canEdit,
    sourceName,
  ]);

  const base = useMemo(() => {
    if (baseWalk === null) return null;
    const counts = new Map<string, number>();
    const rows = new Map<string, Frame>();
    for (const [id, node] of baseWalk.nodes) {
      if (node.status === "ok" || node.status === "disabled") {
        counts.set(id, node.count);
        rows.set(id, node.rows);
      }
    }
    return { counts, rows };
  }, [baseWalk]);

  const rootRows = useMemo(() => new Map(rootFrames.map((r) => [r.rootId, r.rows])), [rootFrames]);

  return useMemo(() => {
    if (views === null) {
      return base === null && rootRows.size === 0
        ? NONE
        : { ...NONE, baseRows: base?.rows ?? null, rootRows, sampleTruncated };
    }
    const inputSchemaOf = (step: Step, saved: readonly SchemaField[]): SchemaField[] | null => {
      if (draftWalk === null || !hasDraft) return null;
      const parent = step.parentStepId ?? null;
      let frame: Frame | undefined;
      if (parent !== null) {
        const node = draftWalk.nodes.get(parent);
        frame = node?.status === "ok" || node?.status === "disabled" ? node.rows : undefined;
      } else {
        frame = rootFrames.find((r) => r.rootId === (step.rootId ?? rootFrames[0]?.rootId))?.rows;
      }
      return frame === undefined ? null : schemaFromFrame(frame, saved);
    };
    const columnOrderOf = createColumnOrderResolver({
      steps: draftSteps,
      savedSteps: baseSteps,
      roots,
      savedRoots,
      rowsOf: (id) => views.get(id)?.rows ?? undefined,
      rootRowsOf: (id) => rootRows.get(id),
      serverResolved: draftWalk === null ? new Set() : serverResolvedStepIds(draftWalk),
      savedOutputNames,
    });
    return {
      views,
      billed,
      baseCounts: base?.counts ?? null,
      baseRows: base?.rows ?? null,
      rootRows,
      sampleTruncated,
      pending: [...views.values()].some((v) => v.status === "pending"),
      inputSchemaOf,
      columnOrderOf,
    };
  }, [
    views,
    base,
    rootRows,
    sampleTruncated,
    draftWalk,
    rootFrames,
    draftSteps,
    baseSteps,
    roots,
    savedRoots,
    savedOutputNames,
    billed,
    hasDraft,
  ]);
}
