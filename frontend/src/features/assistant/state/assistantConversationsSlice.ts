import { createAsyncThunk, createSlice } from "@reduxjs/toolkit";
import { isAxiosError } from "axios";

import {
  converse as converseRequest,
  getConversation as getConversationRequest,
  listConversations as listConversationsRequest,
  updateConversation as updateConversationRequest,
} from "../services/assistantConversationsService";
import type {
  AssistantConversationDetail,
  AssistantConversationSummary,
  AssistantStopReason,
} from "../types";
import {
  awaitSavedTurn,
  extractConverseError,
  isCutOff,
  type ConverseErrorPayload,
  recoveryFailure,
  type ConverseInFlightPhase,
} from "./converseRecovery";

function toSummary(detail: AssistantConversationDetail): AssistantConversationSummary {
  const { id, title, pinned, updatedAt, model, effectiveModel } = detail;
  return { id, title, pinned, updatedAt, model, effectiveModel };
}

function extractErrorMessage(err: unknown, fallback: string): string {
  if (isAxiosError(err)) {
    const data = err.response?.data as Record<string, unknown> | undefined;
    if (typeof data?.error === "string" && data.error) return data.error;
    if (typeof data?.message === "string" && data.message) return data.message;
  }
  if (err instanceof Error && err.message) return err.message;
  return fallback;
}

export type { ConverseErrorPayload };

// HEL-703 design.md D9 (cycle-2 evaluator CR1) — the single source of truth for the free-tier
// CTA-less "request access" copy. `ActiveConversationPanel` (main content) and `SidebarBody`'s
// "chat" section (sidebar list) both render this same locked state independently -- they are two
// different UI surfaces reading the same `currentUser.tier`, so the copy is centralized here
// (rather than duplicated as inline string literals) to keep them from drifting apart.
export const TierRequestAccessCopy = {
  title: "Assistant access is limited",
  description: "Assistant access is limited during this rollout. Request access in Settings.",
};

interface AssistantConversationsState {
  items: AssistantConversationSummary[];
  status: "idle" | "loading" | "succeeded" | "failed";
  error: string | null;
  /** Explicit user selection (sidebar or MobileNavSheet). Null means "fall
   * back to the first item" — `ActiveConversationPanel` derives the
   * effective selection so the panel is never blank (design.md D4). */
  selectedConversationId: string | null;
  /** Set by the sidebar's "New chat" button — forces `ActiveConversationPanel`'s effective
   * selection to null (the empty-state/composer view) even though `items` is non-empty, so a user
   * with existing conversations can start a fresh one. Cleared the instant any conversation is
   * explicitly selected (`setSelectedConversationId`), including the one `MessageComposer` creates
   * on the first send from this state. */
  startingNewConversation: boolean;
  /** The selected conversation's full detail (including transcript),
   * fetched separately via `GET /:id` — distinct from `items`' summary-only
   * data (design.md D4). */
  activeConversation: {
    data: AssistantConversationDetail | null;
    status: "idle" | "loading" | "succeeded" | "failed";
    error: string | null;
  };
  /** HEL-667 design.md D1/D5 — the just-completed turn's outcome signals, captured from a `POST
   * /:id/converse` response only (`GET` never carries them — see `AssistantConversationDetail`'s
   * own doc comment). Exposed SEPARATELY from `activeConversation.data` (rather than read directly
   * off it) so `ActiveConversationPanel`/`MessageTurn` have one deterministic, always-defined
   * source for "does the MOST RECENT turn need a distinct treatment", cleared the instant a new
   * message is sent (`converse.pending`) so a stale badge never lingers into the next in-flight
   * turn, and whenever a different conversation is loaded (`selectConversation.pending`) since the
   * signal only ever describes a turn in THIS conversation. */
  lastTurnOutcome: {
    hopBudgetExhausted: boolean;
    searchedWithNoResults: boolean;
    /** HEL-1637: what ended the turn and, for a stop, the server's plain-language message. */
    stopReason?: AssistantStopReason;
    stopMessage?: string;
  } | null;
  /** HEL-1755 D10 — the model picked in the composer BEFORE any conversation exists. Held here (not component
   *  state) so `startConversationWithMessage` can send it as `model` on the first converse; cleared once that
   *  send lands (the conversation then stores it) and on a fresh "New chat". */
  pendingModel: string | null;
  /** HEL-1755 — the last model-change PATCH failure, shown by the picker; cleared on the next change. */
  modelError: string | null;
  /** HEL-2038 D6 — per conversation id, whether a converse request is waiting for its response ("sending") or was
   *  cut off and is polling for the saved reply ("recovering"). Slice state (not component state) so BOTH send
   *  paths (the composer and the palette auto-send) show the working indicator and lock. */
  converseInFlight: Record<string, ConverseInFlightPhase>;
}

const initialState: AssistantConversationsState = {
  items: [],
  status: "idle",
  error: null,
  selectedConversationId: null,
  startingNewConversation: false,
  activeConversation: {
    data: null,
    status: "idle",
    error: null,
  },
  lastTurnOutcome: null,
  pendingModel: null,
  modelError: null,
  converseInFlight: {},
};

export const fetchConversations = createAsyncThunk<
  AssistantConversationSummary[],
  void,
  { rejectValue: string }
>("assistantConversations/fetchConversations", async (_, { rejectWithValue }) => {
  try {
    return await listConversationsRequest();
  } catch {
    return rejectWithValue("Failed to load conversations.");
  }
});

/** Fetches a conversation's full detail (including transcript) — dispatched
 * whenever the effective selected id changes (design.md D4). */
export const selectConversation = createAsyncThunk<
  AssistantConversationDetail,
  string,
  { rejectValue: string }
>("assistantConversations/selectConversation", async (id, { rejectWithValue }) => {
  try {
    return await getConversationRequest(id);
  } catch (err: unknown) {
    return rejectWithValue(extractErrorMessage(err, "Failed to load conversation."));
  }
});

/** `POST /:id/converse` (HEL-665, reopened composer ticket, design.md D3): on fulfillment, replaces
 * `activeConversation.data` with the response wholesale — mirrors `selectConversation.fulfilled`'s
 * identical update shape, no follow-up `getConversation` call needed (the route's own fetch →
 * converse → append → re-fetch already returns the refreshed detail). Deliberately does NOT wire
 * `pending`/`rejected` into `activeConversation.status`/`error`: those drive `ActiveConversationPanel`'s
 * full-panel loading/error swap, which would hide the transcript AND the composer mid-send — the
 * composer's own local sending/error state (design.md D6) is what surfaces this instead.
 *
 * `idempotencyKey` (HEL-698 design.md D6) — threaded straight through to `converseRequest`. On a
 * converse REJECTION, reconciliation kicks in before giving up: re-fetch the conversation and
 * compare its `lastIdempotencyKey` against the key this call sent. A match proves the send landed
 * server-side (and, by `appendTurn`'s blob-write atomicity, Claude's reply landed with it) — return
 * the fetched detail so the thunk FULFILLS exactly as a successful `converse` would (transcript
 * replaces wholesale, composer clears its input, no error banner). No match, no key, or a failed
 * reconciliation fetch all fall through to the original rejection — preserving today's failure UX,
 * with a retry now idempotency-protected via the key. */
export const converse = createAsyncThunk<
  AssistantConversationDetail,
  { id: string; message: string; idempotencyKey?: string; model?: string },
  { rejectValue: ConverseErrorPayload }
>(
  "assistantConversations/converse",
  async ({ id, message, idempotencyKey, model }, { rejectWithValue, dispatch }) => {
    try {
      return await converseRequest(id, message, idempotencyKey, model);
    } catch (err: unknown) {
      // HEL-703 design.md D9 — the rich `{ code?, message, limit? }` payload (not a plain string)
      // so MessageComposer can distinguish TIER_FORBIDDEN/CHAT_LIMIT_REACHED from a generic/network
      // failure. Computed once and reused for BOTH the reconciliation-miss and no-key rejection
      // paths below (HEL-698 design.md D6) — reconciliation only ever changes whether this call
      // FULFILLS instead; the rejection payload shape is unaffected by whether a key was sent.
      const originalPayload = extractConverseError(err);
      if (idempotencyKey === undefined) return rejectWithValue(originalPayload);
      try {
        const reconciled = await getConversationRequest(id);
        if (reconciled.lastIdempotencyKey === idempotencyKey) return reconciled;
      } catch {
        // Reconciliation fetch itself failed -- fall through to the original rejection below.
      }
      if (!isCutOff(err)) return rejectWithValue(originalPayload);
      // HEL-2038 D5: the request was cut off while the turn keeps running server-side and is saved under this key.
      // Poll for it (never re-send: a same-key re-send while the turn still runs would be charged again).
      dispatch(converseRecoveryStarted(id));
      const outcome = await awaitSavedTurn(id, idempotencyKey);
      if (outcome.kind === "saved") return outcome.detail;
      return rejectWithValue(recoveryFailure(outcome.kind));
    }
  },
);

export const togglePinned = createAsyncThunk<
  AssistantConversationSummary,
  { id: string; pinned: boolean },
  { rejectValue: string }
>("assistantConversations/togglePinned", async ({ id, pinned }, { rejectWithValue }) => {
  try {
    return await updateConversationRequest(id, { pinned });
  } catch {
    return rejectWithValue("Failed to update conversation.");
  }
});

/** HEL-1755 D10 — the composer picker's change on an EXISTING conversation. Optimistic: the reducer applies
 * `model`/`optimisticEffective` on `pending` and restores `previous` on `rejected`; `fulfilled` takes the server's
 * `model` + `effectiveModel` (the only authority on the resolved model). `model: null` is the "Server default"
 * choice (clears the stored model). */
export interface SetConversationModelArgs {
  id: string;
  model: string | null;
  optimisticEffective: string;
  previous: { model: string | null; effectiveModel: string };
}

export const setConversationModel = createAsyncThunk<
  AssistantConversationSummary,
  SetConversationModelArgs,
  { rejectValue: string }
>("assistantConversations/setConversationModel", async ({ id, model }, { rejectWithValue }) => {
  try {
    return await updateConversationRequest(id, { model });
  } catch (err: unknown) {
    return rejectWithValue(extractErrorMessage(err, "Failed to change the model."));
  }
});

/** HEL-693 design.md D6 — mirrors `togglePinned`'s shape, but rejects with the server's message
 * (via `extractErrorMessage`) rather than a constant: a rename failure is surfaced inline next to
 * the row being edited (`SidebarItemList`'s `onRename` error state), so the caller benefits from
 * knowing *why* it failed the way `selectConversation`/`converse` already do. */
export const renameConversation = createAsyncThunk<
  AssistantConversationSummary,
  { id: string; title: string },
  { rejectValue: string }
>("assistantConversations/renameConversation", async ({ id, title }, { rejectWithValue }) => {
  try {
    return await updateConversationRequest(id, { title });
  } catch (err: unknown) {
    return rejectWithValue(extractErrorMessage(err, "Failed to rename conversation."));
  }
});

const assistantConversationsSlice = createSlice({
  name: "assistantConversations",
  initialState,
  reducers: {
    setSelectedConversationId(state, action: { payload: string | null }) {
      state.selectedConversationId = action.payload;
      state.startingNewConversation = false;
    },
    startNewConversation(state) {
      state.startingNewConversation = true;
      state.pendingModel = null;
      state.modelError = null;
    },
    /** HEL-1755: the composer's pick while no conversation exists; `null` forgets it. */
    setPendingModel(state, action: { payload: string | null }) {
      state.pendingModel = action.payload;
    },
    /** `MessageComposer`'s null-`conversationId` send path calls `createConversation` directly
     *  (outside any thunk lifecycle here), so the sidebar's `items` list -- populated once by
     *  `fetchConversations` on mount -- never otherwise learns a new conversation exists. Inserts it
     *  directly rather than a full refetch, at the position matching the backend's own list order
     *  (`AssistantConversationRepository`: `ORDER BY pinned DESC, updated_at DESC`) -- a fresh,
     *  unpinned conversation goes after any existing pinned ones, not always at index 0. */
    conversationCreated(state, action: { payload: AssistantConversationDetail }) {
      const insertAt = state.items.findIndex((item) => !item.pinned);
      const index = insertAt === -1 ? state.items.length : insertAt;
      state.items.splice(index, 0, toSummary(action.payload));
    },
    /** HEL-2038 D6: the converse request for `payload` (a conversation id) was cut off and is now polling. */
    converseRecoveryStarted(state, action: { payload: string }) {
      state.converseInFlight[action.payload] = "recovering";
    },
  },
  extraReducers: (builder) => {
    builder
      .addCase(fetchConversations.pending, (state) => {
        state.status = "loading";
        state.error = null;
      })
      .addCase(fetchConversations.fulfilled, (state, action) => {
        state.items = action.payload;
        state.status = "succeeded";
        state.error = null;
      })
      .addCase(fetchConversations.rejected, (state, action) => {
        state.status = "failed";
        state.error = action.payload ?? "Failed to load conversations.";
      })
      .addCase(selectConversation.pending, (state) => {
        state.activeConversation.status = "loading";
        state.activeConversation.error = null;
        // HEL-667 design.md D5 — a different conversation's own turn-outcome signal (or none at
        // all, for a GET) is about to replace whatever's here; never let a prior selection's badge
        // survive into this one.
        state.lastTurnOutcome = null;
        // A model-change failure belongs to the conversation it happened in.
        state.modelError = null;
      })
      .addCase(selectConversation.fulfilled, (state, action) => {
        state.activeConversation.data = action.payload;
        state.activeConversation.status = "succeeded";
        state.activeConversation.error = null;
      })
      .addCase(selectConversation.rejected, (state, action) => {
        state.activeConversation.status = "failed";
        state.activeConversation.error = action.payload ?? "Failed to load conversation.";
      })
      .addCase(togglePinned.fulfilled, (state, action) => {
        const idx = state.items.findIndex((c) => c.id === action.payload.id);
        if (idx !== -1) state.items[idx] = action.payload;
      })
      .addCase(renameConversation.fulfilled, (state, action) => {
        const idx = state.items.findIndex((c) => c.id === action.payload.id);
        if (idx !== -1) state.items[idx] = action.payload;
        // Keeps the active-conversation panel heading (which reads
        // `activeConversation.data.title` directly, not `items`) in sync when the
        // renamed row is the one currently open (design.md D6).
        if (state.activeConversation.data?.id === action.payload.id) {
          state.activeConversation.data.title = action.payload.title;
        }
      })
      .addCase(converse.pending, (state, action) => {
        // HEL-667 design.md D5 tasks.md 6.3 — "cleared on the next send": a fresh message means any
        // outcome badge describing the PREVIOUS turn is stale the instant a new one is in flight.
        state.lastTurnOutcome = null;
        state.converseInFlight[action.meta.arg.id] = "sending";
      })
      .addCase(converse.rejected, (state, action) => {
        delete state.converseInFlight[action.meta.arg.id];
      })
      .addCase(setConversationModel.pending, (state, action) => {
        state.modelError = null;
        const { id, model, optimisticEffective } = action.meta.arg;
        if (state.activeConversation.data?.id === id) {
          state.activeConversation.data.model = model;
          state.activeConversation.data.effectiveModel = optimisticEffective;
        }
      })
      .addCase(setConversationModel.fulfilled, (state, action) => {
        const { id, model, effectiveModel } = action.payload;
        if (state.activeConversation.data?.id === id) {
          state.activeConversation.data.model = model;
          state.activeConversation.data.effectiveModel = effectiveModel;
        }
        const idx = state.items.findIndex((c) => c.id === id);
        if (idx !== -1) state.items[idx] = action.payload;
      })
      .addCase(setConversationModel.rejected, (state, action) => {
        const { id, previous } = action.meta.arg;
        if (state.activeConversation.data?.id === id) {
          state.activeConversation.data.model = previous.model;
          state.activeConversation.data.effectiveModel = previous.effectiveModel;
        }
        state.modelError = action.payload ?? "Failed to change the model.";
      })
      .addCase(converse.fulfilled, (state, action) => {
        const sentTo = action.meta.arg.id;
        delete state.converseInFlight[sentTo];
        // HEL-2038 D6: a reply that lands after the user opened another conversation must not replace that panel.
        if (
          state.activeConversation.data?.id !== sentTo &&
          state.selectedConversationId !== sentTo
        ) {
          return;
        }
        // pendingModel is only ever set for a not-yet-created conversation, so a reply dropped above leaves it alone.
        // The conversation now stores whatever the first send picked.
        state.pendingModel = null;
        state.activeConversation.data = action.payload;
        state.activeConversation.status = "succeeded";
        state.activeConversation.error = null;
        state.lastTurnOutcome = {
          hopBudgetExhausted: action.payload.hopBudgetExhausted ?? false,
          searchedWithNoResults: action.payload.searchedWithNoResults ?? false,
          stopReason: action.payload.stopReason,
          stopMessage: action.payload.stopMessage,
        };
      });
  },
});

export const {
  setSelectedConversationId,
  startNewConversation,
  conversationCreated,
  converseRecoveryStarted,
  setPendingModel,
} = assistantConversationsSlice.actions;
export const assistantConversationsReducer = assistantConversationsSlice.reducer;
