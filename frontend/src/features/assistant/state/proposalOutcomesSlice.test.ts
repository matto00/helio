import { configureStore } from "@reduxjs/toolkit";

import { assistantConversationsReducer, converse } from "./assistantConversationsSlice";
import {
  outcomeRecorded,
  proposalOutcomesReducer,
  selectProposalOutcomes,
} from "./proposalOutcomesSlice";
import type { ProposalOutcome } from "../proposalOutcomeTypes";
import type { AssistantConversationDetail } from "../types";

// HEL-2043 D5: the slice is seeded from every conversation response that carries `proposalOutcomes`, never cleared by
// one that does not, and an outcome survives the next send.

const applied: ProposalOutcome = {
  toolUseId: "t1",
  kind: "dashboard",
  status: "applied",
  retryable: false,
  links: [{ kind: "dashboard", id: "d1", name: "Board" }],
  notes: [],
  updatedAt: "2026-01-01T00:00:00Z",
};

function detail(extra: Partial<AssistantConversationDetail> = {}): AssistantConversationDetail {
  return {
    id: "c1",
    title: "T",
    pinned: false,
    updatedAt: "2026-01-01T00:00:00Z",
    transcript: [],
    ...extra,
  };
}

function makeStore() {
  return configureStore({
    reducer: {
      assistantConversations: assistantConversationsReducer,
      proposalOutcomes: proposalOutcomesReducer,
    },
  });
}

function converseFulfilled(payload: AssistantConversationDetail) {
  return converse.fulfilled(payload, "req", { id: "c1", message: "hi" });
}

describe("proposalOutcomesSlice", () => {
  it("is seeded by a conversation response that carries outcomes", () => {
    const store = makeStore();
    store.dispatch(converseFulfilled(detail({ proposalOutcomes: [applied] })));
    expect(selectProposalOutcomes(store.getState(), "c1")).toEqual({ t1: applied });
  });

  it("keeps what it has when a response has no proposalOutcomes field (never cleared by an absent field)", () => {
    const store = makeStore();
    store.dispatch(outcomeRecorded({ conversationId: "c1", outcome: applied }));
    store.dispatch(converseFulfilled(detail()));
    expect(selectProposalOutcomes(store.getState(), "c1")).toEqual({ t1: applied });
  });

  it("the server's list replaces the conversation's outcomes when present, including an empty list", () => {
    const store = makeStore();
    store.dispatch(outcomeRecorded({ conversationId: "c1", outcome: applied }));
    store.dispatch(converseFulfilled(detail({ proposalOutcomes: [] })));
    expect(selectProposalOutcomes(store.getState(), "c1")).toEqual({});
  });

  it("an outcome survives a send: apply, then a converse response carrying it", () => {
    const store = makeStore();
    store.dispatch(outcomeRecorded({ conversationId: "c1", outcome: applied }));
    store.dispatch(converseFulfilled(detail({ proposalOutcomes: [applied] })));
    expect(selectProposalOutcomes(store.getState(), "c1").t1?.status).toBe("applied");
  });

  it("keeps conversations apart", () => {
    const store = makeStore();
    store.dispatch(outcomeRecorded({ conversationId: "c1", outcome: applied }));
    expect(selectProposalOutcomes(store.getState(), "c2")).toEqual({});
  });
});
