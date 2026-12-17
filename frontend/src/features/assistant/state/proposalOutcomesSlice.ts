import { createSlice } from "@reduxjs/toolkit";

import type { ProposalOutcome } from "../proposalOutcomeTypes";
import { parseProposalOutcomes } from "../proposalOutcomeWire";
import type { AssistantConversationDetail } from "../types";
import { conversationCreated, converse, selectConversation } from "./assistantConversationsSlice";

// HEL-2043 D5: the recorded outcome of every proposal, per conversation, keyed by the `propose_*` tool_use id. Seeded from
// EVERY conversation response that carries `proposalOutcomes` (the server's list is then the whole truth for that
// conversation) and never cleared by one that does not (an older server, a recovery result): an absent field means
// "keep what I have". Kept apart from `assistantConversationsSlice` (file budget, and a response replaces that slice's
// detail wholesale while outcomes must outlive it).

type OutcomesByToolUse = Record<string, ProposalOutcome>;

interface ProposalOutcomesState {
  byConversation: Record<string, OutcomesByToolUse>;
  /** Conversations this session has loaded at least once, even one whose response carried no outcomes (a conversation with
   *  nothing decided has no `proposalOutcomes`, so `byConversation` cannot say whether it was loaded). */
  loaded: Record<string, true>;
}

const initialState: ProposalOutcomesState = { byConversation: {}, loaded: {} };

const EMPTY: OutcomesByToolUse = Object.freeze({}) as OutcomesByToolUse;

function seed(state: ProposalOutcomesState, detail: AssistantConversationDetail | undefined) {
  // `detail` is absent only for a stubbed service that resolved nothing; a real response always carries an id.
  if (detail?.id !== undefined) state.loaded[detail.id] = true;
  if (detail?.proposalOutcomes === undefined) return;
  const next: OutcomesByToolUse = {};
  for (const outcome of parseProposalOutcomes(detail.proposalOutcomes)) {
    next[outcome.toolUseId] = outcome;
  }
  state.byConversation[detail.id] = next;
}

const proposalOutcomesSlice = createSlice({
  name: "proposalOutcomes",
  initialState,
  reducers: {
    /** One outcome from an apply, reject or poll answer. */
    outcomeRecorded(
      state,
      action: { payload: { conversationId: string; outcome: ProposalOutcome } },
    ) {
      const { conversationId, outcome } = action.payload;
      state.byConversation[conversationId] = {
        ...state.byConversation[conversationId],
        [outcome.toolUseId]: outcome,
      };
    },
  },
  extraReducers: (builder) => {
    builder
      .addCase(selectConversation.fulfilled, (state, action) => seed(state, action.payload))
      .addCase(converse.fulfilled, (state, action) => seed(state, action.payload))
      .addCase(conversationCreated, (state, action) => seed(state, action.payload));
  },
});

export const { outcomeRecorded } = proposalOutcomesSlice.actions;
export const proposalOutcomesReducer = proposalOutcomesSlice.reducer;

/** The conversation's outcomes by tool_use id; a stable empty object when none (so selectors do not re-render). Reads
 *  defensively: a test store that renders the chat without this slice has none. */
export function selectProposalOutcomes(
  state: { proposalOutcomes?: ProposalOutcomesState },
  conversationId: string,
): OutcomesByToolUse {
  return state.proposalOutcomes?.byConversation[conversationId] ?? EMPTY;
}

/** Whether this session has already loaded the conversation (its outcomes are then not "first seen" when they change). */
export function selectConversationLoaded(
  state: { proposalOutcomes?: ProposalOutcomesState },
  conversationId: string,
): boolean {
  return state.proposalOutcomes?.loaded[conversationId] === true;
}
