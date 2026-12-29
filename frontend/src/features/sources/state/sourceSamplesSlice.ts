import {
  createAsyncThunk,
  createSelector,
  createSlice,
  type PayloadAction,
} from "@reduxjs/toolkit";

import { clearAuth } from "../../auth/state/authSlice";
import { extractErrorMessage } from "../../../services/extractErrorMessage";
import type { RootFrame, SourceFrames } from "../../pipelines/evaluator/evaluatePipeline";
import type { Frame } from "../../pipelines/evaluator/value";
import { decodeRow } from "../../pipelines/evaluator/wire";
import type { PipelineRoot } from "../../pipelines/types/pipelineStep";
import { fetchSourceSample as fetchSourceSampleRequest } from "../services/dataSourceService";
import type { SourceSample } from "../types/dataSource";
import { isSourceReadBilled } from "../services/sourceReadBilled";

// HEL-1628 (owner ruling C, `client-memory`): the in-memory sample store behind the pipeline editor's draft
// preview. Nothing here is persisted -- no localStorage, no sessionStorage, no redux-persist -- so a page reload
// starts empty. A source is captured once when the editor opens with nothing cached; after that only an explicit
// refresh (`force`) re-fetches it. Never fetched per edit.

export interface SourceSampleEntry {
  /** `waiting` (HEL-2288): an automatic read was refused because the source bills for every read. */
  status: "loading" | "ready" | "error" | "waiting";
  /** The last good sample: kept while a refresh is loading, and after a failed refresh. */
  sample?: SourceSample;
  error?: string;
  /** HEL-2288: the read button that was pressed for the latest request: the one place that announces its failure. */
  announcer?: string;
  /** `Date.now()` when the latest request was sent. */
  requestedAt: number;
  /** HEL-2316: the latest request; only its answer is kept, so one sent before an edit cannot bring the old rows back. */
  requestId?: string;
}

export interface SourceSamplesState {
  entries: Record<string, SourceSampleEntry>;
  /** Bumped on sign-out. A request sent in an earlier epoch is dropped when it settles, so a response that lands
   *  after sign-out can never repopulate the store with the previous user's rows. */
  epoch: number;
  /** HEL-2288: sources the server refused to read unasked. */
  billed?: Record<string, true>;
}

const initialState: SourceSamplesState = { entries: {}, epoch: 0 };

interface SamplesRootState {
  sourceSamples: SourceSamplesState;
}

export interface FetchSourceSampleArg {
  sourceId: string;
  /** Set only by the refresh control: re-fetch even though an entry exists. */
  force?: boolean;
  /** HEL-1648: the pipeline page the request is made from, so a source the caller does not own can be sampled
   *  through a pipeline that uses it. Never remembered per entry: each request names the CURRENT page's pipeline. */
  pipelineId?: string;
  /** HEL-2288: the user asked for this read; needed for a source that bills for every read. */
  load?: boolean;
  /** HEL-2288: the pressed button's id (see `SourceSampleEntry.announcer`). */
  announcer?: string;
  /** HEL-2288: read again when the held entry was requested before this time (once per page visit). */
  staleBefore?: number;
}

interface FetchFulfilled {
  sourceId: string;
  sample: SourceSample;
  epoch: number;
}

interface FetchRejected {
  sourceId: string;
  message: string;
  /** HEL-2288: refused as a billed read nobody asked for: not a failure. */
  refused: boolean;
  epoch: number;
}

export const fetchSourceSample = createAsyncThunk<
  FetchFulfilled,
  FetchSourceSampleArg,
  { state: SamplesRootState; rejectValue: FetchRejected }
>(
  "sourceSamples/fetch",
  async ({ sourceId, pipelineId, load }, { getState, rejectWithValue }) => {
    const epoch = getState().sourceSamples.epoch;
    try {
      const sample = load
        ? await fetchSourceSampleRequest(sourceId, pipelineId, true)
        : await fetchSourceSampleRequest(sourceId, pipelineId);
      return { sourceId, sample, epoch };
    } catch (err) {
      return rejectWithValue({
        sourceId,
        message: extractErrorMessage(err, "Sample unavailable."),
        refused: !load && isSourceReadBilled(err),
        epoch,
      });
    }
  },
  {
    // One request at a time per source, and capture-once: an existing entry (ready OR failed) is not
    // re-fetched unless the refresh control forced it. A failed first capture is not retried automatically,
    // so a source that always fails cannot burn the 30/min source-fetch budget.
    // HEL-2288: a source known to bill per read is never read without `load`; `staleBefore` re-reads an entry from an
    // earlier page visit, once.
    condition: ({ sourceId, force, load, staleBefore }, { getState }) => {
      const { entries, billed } = getState().sourceSamples;
      const entry = entries[sourceId];
      if (entry?.status === "loading") return false;
      if (!load && billed?.[sourceId]) return false;
      if (force === true || entry === undefined) return true;
      return staleBefore !== undefined && entry.requestedAt < staleBefore;
    },
  },
);

const sourceSamplesSlice = createSlice({
  name: "sourceSamples",
  initialState,
  reducers: {
    /** HEL-2316: the source's settings were edited, so the next editor reads it again, as after a page reload. */
    sourceSampleDropped: (state, action: PayloadAction<string>) => {
      delete state.entries[action.payload];
    },
  },
  extraReducers: (builder) => {
    builder
      .addCase(fetchSourceSample.pending, (state, action) => {
        const { sourceId } = action.meta.arg;
        state.entries[sourceId] = {
          status: "loading",
          sample: state.entries[sourceId]?.sample,
          announcer: action.meta.arg.announcer,
          requestedAt: Date.now(),
          requestId: action.meta.requestId,
        };
      })
      .addCase(fetchSourceSample.fulfilled, (state, action) => {
        const { sourceId, sample, epoch } = action.payload;
        if (epoch !== state.epoch) return;
        if (state.entries[sourceId]?.requestId !== action.meta.requestId) return;
        state.entries[sourceId] = {
          status: "ready",
          sample,
          requestedAt: state.entries[sourceId]?.requestedAt ?? Date.now(),
        };
      })
      .addCase(fetchSourceSample.rejected, (state, action) => {
        if (action.meta.condition || action.payload === undefined) return;
        const { sourceId, message, refused, epoch } = action.payload;
        if (epoch !== state.epoch) return;
        if (state.entries[sourceId]?.requestId !== action.meta.requestId) return;
        if (refused) state.billed = { ...state.billed, [sourceId]: true };
        state.entries[sourceId] = {
          status: refused ? "waiting" : "error",
          sample: state.entries[sourceId]?.sample,
          error: refused ? undefined : message,
          announcer: state.entries[sourceId]?.announcer,
          requestedAt: state.entries[sourceId]?.requestedAt ?? Date.now(),
        };
      })
      .addCase(clearAuth, (state) => ({ entries: {}, epoch: state.epoch + 1 }));
  },
});

export const { sourceSampleDropped } = sourceSamplesSlice.actions;
export const sourceSamplesReducer = sourceSamplesSlice.reducer;

// --- selectors (shaped for the HEL-1581 evaluator's inputs; HEL-1631 (e) wires them) -----------------------------

export const selectSourceSampleEntry = (
  state: SamplesRootState,
  sourceId: string,
): SourceSampleEntry | undefined => state.sourceSamples.entries[sourceId];

/** The latest good sample of a source (raw wire encoding), if one was captured. */
export const selectSourceSample = (
  state: SamplesRootState,
  sourceId: string,
): SourceSample | undefined => state.sourceSamples.entries[sourceId]?.sample;

const decoded = new WeakMap<SourceSample, Frame>();

/** Decodes a sample's rows into the evaluator's value model, once per sample object (so a frame keeps its
 *  identity until the sample is refreshed, which is what lets the evaluator reuse cached step results). */
export function sampleFrame(sample: SourceSample): Frame {
  let frame = decoded.get(sample);
  if (frame === undefined) {
    frame = sample.rows.map(decodeRow);
    decoded.set(sample, frame);
  }
  return frame;
}

/** The evaluator's `RootFrame[]` for a pipeline's roots: `rootId` is the pipeline root id, rows come from the
 *  sample of that root's `dataSourceId`. A root whose source has no sample yet is omitted. */
export const selectRootFrames = createSelector(
  [
    (state: SamplesRootState) => state.sourceSamples.entries,
    (_state: SamplesRootState, roots: readonly PipelineRoot[]) => roots,
  ],
  (entries, roots): RootFrame[] =>
    roots.flatMap((root) => {
      const sample = entries[root.dataSourceId]?.sample;
      return sample === undefined ? [] : [{ rootId: root.id, rows: sampleFrame(sample) }];
    }),
);

/** The evaluator's `SourceFrames` (keyed by source id, `complete` false for a truncated sample) for `ids`. A
 *  source without a sample is omitted. */
export const selectSourceFrames = createSelector(
  [
    (state: SamplesRootState) => state.sourceSamples.entries,
    (_state: SamplesRootState, ids: readonly string[]) => ids,
  ],
  (entries, ids): SourceFrames =>
    Object.fromEntries(
      ids.flatMap((id) => {
        const sample = entries[id]?.sample;
        return sample === undefined
          ? []
          : [[id, { rows: sampleFrame(sample), complete: !sample.truncated }] as const];
      }),
    ),
);
