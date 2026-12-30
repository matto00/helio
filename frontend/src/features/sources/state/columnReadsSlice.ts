// HEL-2321 D6a: the column reads of BigQuery and Snowflake sources that this app started. Each can cost money, so there is at most one at a
// time per source. It is kept here, not in the edit form, so a form closed and opened again still sees the read running and how it ended.
// Sign-out resets the slice (the root reducer), and an answer that arrives afterwards matches no request.

import { createSlice, nanoid, type Dispatch, type PayloadAction } from "@reduxjs/toolkit";
import { isAxiosError } from "axios";

import { dispatchIfSameSession, getSessionEpoch } from "../../../shared/session/sessionEpoch";
import type { AppDispatch, RootState } from "../../../store/store";
import { rereadAfterSave, type WarehouseSource } from "../editSettings/editWarehouseSettings";
import { fetchSources as fetchSourcesRequest, refreshSource } from "../services/dataSourceService";
import { patchSourceConfig } from "../services/sourceConfigEditService";
import type { DataSource } from "../types/dataSource";
import type { EditSourceResult, SourceConfigPatch } from "../types/sourceConfigEdit";
import { messageOf, serverMessage } from "../utils/requestMessage";
import { sourceSampleDropped } from "./sourceSamplesSlice";
import { fetchSourceReferences, fetchSources, updateSource } from "./sourcesSlice";

/** `reread`: "Re-read columns"; `refresh`: "Refresh source"; `save`: a confirmed save, from the moment it is sent. */
export type ColumnReadBy = "reread" | "refresh" | "save";

export type ColumnReadOutcome =
  | { kind: "read" }
  | { kind: "none" }
  | { kind: "failed"; reason?: string }
  | { kind: "savedUnread"; reason: string }
  | { kind: "notSaved"; reason: string }
  /** A save without a refusal: a 5xx (`reason` is the server's text) or no answer. */
  | { kind: "saveUnknown"; reason?: string };

export interface ColumnReadEntry {
  running?: { by: ColumnReadBy; requestId: string };
  outcome?: ColumnReadOutcome;
  /** The edit form that has shown `outcome`; another form (opened after that one closed) drops it. */
  seenBy?: string;
}

interface ColumnReadsState {
  entries: Record<string, ColumnReadEntry>;
}

const initialState: ColumnReadsState = { entries: {} };

const columnReadsSlice = createSlice({
  name: "columnReads",
  initialState,
  reducers: {
    columnReadStarted: (
      state,
      action: PayloadAction<{ sourceId: string; by: ColumnReadBy; requestId: string }>,
    ) => {
      const { sourceId, by, requestId } = action.payload;
      state.entries[sourceId] = { running: { by, requestId } };
    },
    columnReadEnded: (
      state,
      action: PayloadAction<{ sourceId: string; requestId: string; outcome?: ColumnReadOutcome }>,
    ) => {
      const { sourceId, requestId, outcome } = action.payload;
      if (state.entries[sourceId]?.running?.requestId !== requestId) return;
      state.entries[sourceId] = { outcome };
    },
    columnOutcomeSeen: (state, action: PayloadAction<{ sourceId: string; formId: string }>) => {
      const entry = state.entries[action.payload.sourceId];
      if (entry?.outcome) entry.seenBy = action.payload.formId;
    },
    columnOutcomeDismissed: (state, action: PayloadAction<string>) => {
      const entry = state.entries[action.payload];
      if (!entry) return;
      delete entry.outcome;
      delete entry.seenBy;
    },
  },
});

export const { columnReadStarted, columnReadEnded, columnOutcomeSeen, columnOutcomeDismissed } =
  columnReadsSlice.actions;
export const columnReadsReducer = columnReadsSlice.reducer;

/** The list again, without the `fetchSources` thunk: its failure marks the list failed, and the source's page then replaces itself, open
 *  form and typed text included. A failure here leaves the list's status and the loaded sources as they are, except that `answer`, the
 *  server's last word on this source, takes its place in the list (`updateSource.fulfilled` replaces that one, and none if it has left).
 *  Nothing is written after the session of `epoch` has ended. */
async function reloadSources(dispatch: AppDispatch, epoch: number, answer?: DataSource) {
  try {
    const items = await fetchSourcesRequest();
    dispatchIfSameSession(dispatch, epoch, fetchSources.fulfilled(items, nanoid()));
  } catch {
    if (!answer) return;
    const { id, name } = answer;
    dispatchIfSameSession(dispatch, epoch, updateSource.fulfilled(answer, nanoid(), { id, name }));
  }
}

/** Marks a read of `sourceId` as running; `null` while another one is. */
function begin(dispatch: Dispatch, state: RootState, sourceId: string, by: ColumnReadBy) {
  if (state.columnReads.entries[sourceId]?.running) return null;
  const requestId = nanoid();
  dispatch(columnReadStarted({ sourceId, by, requestId }));
  return (outcome?: ColumnReadOutcome) =>
    dispatch(columnReadEnded({ sourceId, requestId, outcome }));
}

const found = (source: DataSource): ColumnReadOutcome => ({
  kind: source.inferredSchema.length > 0 ? "read" : "none",
});

/** One refresh of a saved source, then the list again (the saved settings may not be the ones the page holds). Resolves to how it ended,
 *  or to `null` when a read of this source was already running and nothing was sent. */
export const readColumns =
  (source: WarehouseSource, by: "reread" | "refresh") =>
  async (dispatch: AppDispatch, getState: () => RootState) => {
    const end = begin(dispatch, getState(), source.id, by);
    if (!end) return null;
    const epoch = getSessionEpoch();
    let outcome: ColumnReadOutcome;
    let read: DataSource | undefined;
    try {
      read = await refreshSource(source.id, source.type);
      outcome = found(read);
    } catch (err) {
      outcome = { kind: "failed", reason: serverMessage(err) };
    }
    await reloadSources(dispatch, epoch, read);
    end(outcome);
    return outcome;
  };

/** A confirmed save and the column read it asks for, as one running read. Resolves to `null` when a read of this source was already
 *  running; rejects with the request's error when the settings were not saved. */
export const saveAndReadColumns =
  (source: WarehouseSource, patch: SourceConfigPatch, onSaved?: () => void) =>
  async (dispatch: AppDispatch, getState: () => RootState) => {
    const end = begin(dispatch, getState(), source.id, "save");
    if (!end) return null;
    const epoch = getSessionEpoch();
    let result: EditSourceResult;
    try {
      result = await patchSourceConfig(source.id, patch);
    } catch (err) {
      // Only a refusal says for certain that nothing was saved.
      const status = isAxiosError(err) ? err.response?.status : undefined;
      const refused = status !== undefined && status >= 400 && status < 500;
      if (refused) {
        end({ kind: "notSaved", reason: messageOf(err) });
      } else {
        // The save may have gone through, so a form opened again must hold what is stored. This never rejects.
        await reloadSources(dispatch, epoch);
        end({ kind: "saveUnknown", reason: serverMessage(err) });
      }
      throw err;
    }
    // HEL-2316: rows read with the old settings are no longer this source's, whether or not the columns could be read.
    dispatch(sourceSampleDropped(source.id));
    onSaved?.();
    let readError = result.fetchError;
    let columns = result.source;
    if (!readError) {
      try {
        columns = (await rereadAfterSave(source)) ?? columns;
      } catch (err) {
        readError = messageOf(err);
      }
    }
    // `columns` is the refresh's source when one worked, else the PATCH's, which holds what was saved.
    await reloadSources(dispatch, epoch, columns);
    void dispatch(fetchSourceReferences());
    const outcome: ColumnReadOutcome = readError
      ? { kind: "savedUnread", reason: readError }
      : found(columns);
    end(outcome);
    return { result, outcome };
  };
