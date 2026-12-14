// HEL-2038 D5/D6/D7 — the converse thunk's cut-off recovery and the slice's per-conversation in-flight state.
// Real store + real `converseRecovery`; only the HTTP service is mocked, and the 3 s poll runs on fake timers.

import { configureStore } from "@reduxjs/toolkit";
import { AxiosError, type AxiosResponse } from "axios";

import {
  assistantConversationsReducer,
  converse,
  setSelectedConversationId,
} from "./assistantConversationsSlice";
import * as service from "../services/assistantConversationsService";
import type { AssistantConversationDetail } from "../types";
import { bumpSessionEpoch } from "../../../shared/session/sessionEpoch";

jest.mock("../services/assistantConversationsService", () =>
  require("../test/assistantConversationsSliceMockFactories").assistantConversationsServiceMock(),
);

const converseMock = jest.mocked(service.converse);
const getConversationMock = jest.mocked(service.getConversation);

function makeStore() {
  return configureStore({ reducer: { assistantConversations: assistantConversationsReducer } });
}

function detailFor(id: string, key?: string): AssistantConversationDetail {
  return {
    id,
    title: `Chat ${id}`,
    pinned: false,
    updatedAt: "2026-12-14T00:00:00Z",
    transcript: [{ role: "assistant", content: [{ blockType: "text", text: `reply ${id}` }] }],
    lastIdempotencyKey: key,
  };
}

function cutOff(): AxiosError {
  return new AxiosError("Network Error", "ERR_NETWORK");
}

function httpError(status: number, data: unknown): AxiosError {
  return new AxiosError("failed", undefined, undefined, undefined, {
    status,
    data,
    statusText: "",
    headers: {},
    config: {} as AxiosResponse["config"],
  } as AxiosResponse);
}

beforeEach(() => {
  jest.resetAllMocks();
  jest.useFakeTimers();
});

afterEach(() => {
  jest.useRealTimers();
});

describe("converse thunk — cut-off recovery", () => {
  it("polls for the saved reply after a cut-off and fulfils with it, sending the message exactly once", async () => {
    converseMock.mockRejectedValueOnce(cutOff());
    // The immediate reconcile misses (the turn is still running), then two polls miss, the third hits.
    getConversationMock
      .mockResolvedValueOnce(detailFor("conv-1", "older"))
      .mockResolvedValueOnce(detailFor("conv-1", "older"))
      .mockResolvedValueOnce(detailFor("conv-1", "older"))
      .mockResolvedValueOnce(detailFor("conv-1", "key-1"));
    const store = makeStore();
    store.dispatch(setSelectedConversationId("conv-1"));

    const pending = store.dispatch(
      converse({ id: "conv-1", message: "build", idempotencyKey: "key-1" }),
    );
    await jest.advanceTimersByTimeAsync(1);
    expect(store.getState().assistantConversations.converseInFlight).toEqual({
      "conv-1": "recovering",
    });

    await jest.advanceTimersByTimeAsync(10_000);
    const result = await pending;

    expect(result.type).toBe("assistantConversations/converse/fulfilled");
    expect(converseMock).toHaveBeenCalledTimes(1);
    expect(store.getState().assistantConversations.activeConversation.data).toEqual(
      detailFor("conv-1", "key-1"),
    );
    expect(store.getState().assistantConversations.converseInFlight).toEqual({});
  });

  it("recovers from the shared CONVERSE_TIMEOUT 503 the same way", async () => {
    converseMock.mockRejectedValueOnce(
      httpError(503, { code: "CONVERSE_TIMEOUT", message: "The assistant is still working." }),
    );
    getConversationMock
      .mockResolvedValueOnce(detailFor("conv-1", "older"))
      .mockResolvedValueOnce(detailFor("conv-1", "key-1"));
    const store = makeStore();
    store.dispatch(setSelectedConversationId("conv-1"));

    const pending = store.dispatch(
      converse({ id: "conv-1", message: "build", idempotencyKey: "key-1" }),
    );
    await jest.advanceTimersByTimeAsync(10_000);

    expect((await pending).type).toBe("assistantConversations/converse/fulfilled");
    expect(converseMock).toHaveBeenCalledTimes(1);
  });

  it("rejects with CONVERSE_RECOVERY_EXPIRED when the 300 s window ends", async () => {
    converseMock.mockRejectedValueOnce(cutOff());
    getConversationMock.mockResolvedValue(detailFor("conv-1", "older"));
    const store = makeStore();

    const pending = store.dispatch(
      converse({ id: "conv-1", message: "build", idempotencyKey: "key-1" }),
    );
    await jest.advanceTimersByTimeAsync(310_000);
    const result = await pending;

    expect(result.type).toBe("assistantConversations/converse/rejected");
    expect(result.payload).toMatchObject({ code: "CONVERSE_RECOVERY_EXPIRED" });
    expect(store.getState().assistantConversations.converseInFlight).toEqual({});
  });

  it("rejects with CONVERSE_UNREACHABLE when the polls cannot reach the server", async () => {
    converseMock.mockRejectedValueOnce(cutOff());
    getConversationMock.mockRejectedValue(cutOff());
    const store = makeStore();

    const pending = store.dispatch(
      converse({ id: "conv-1", message: "build", idempotencyKey: "key-1" }),
    );
    await jest.advanceTimersByTimeAsync(60_000);
    const result = await pending;

    expect(result.payload).toMatchObject({ code: "CONVERSE_UNREACHABLE" });
    expect(store.getState().assistantConversations.converseInFlight).toEqual({});
  });

  it("rejects with SESSION_CHANGED (and writes nothing) when the session ends mid-poll", async () => {
    converseMock.mockRejectedValueOnce(cutOff());
    getConversationMock.mockImplementation(async () => {
      bumpSessionEpoch();
      return detailFor("conv-1", "older");
    });
    const store = makeStore();

    const pending = store.dispatch(
      converse({ id: "conv-1", message: "build", idempotencyKey: "key-1" }),
    );
    await jest.advanceTimersByTimeAsync(10_000);
    const result = await pending;

    expect(result.payload).toMatchObject({ code: "SESSION_CHANGED" });
    expect(store.getState().assistantConversations.activeConversation.data).toBeNull();
  });

  it("does not poll after a real failure: one reconcile, then the server's own error", async () => {
    converseMock.mockRejectedValueOnce(httpError(502, { error: "Claude API error (500)" }));
    getConversationMock.mockResolvedValueOnce(detailFor("conv-1", "older"));
    const store = makeStore();

    const result = await store.dispatch(
      converse({ id: "conv-1", message: "build", idempotencyKey: "key-1" }),
    );

    expect(result.payload).toMatchObject({ message: "Claude API error (500)" });
    expect(getConversationMock).toHaveBeenCalledTimes(1);
    expect(store.getState().assistantConversations.converseInFlight).toEqual({});
  });
});

describe("converse fulfilled — which conversation it applies to", () => {
  it("leaves the open panel alone when the user switched to another conversation", async () => {
    converseMock.mockResolvedValueOnce(detailFor("conv-A"));
    const store = makeStore();
    store.dispatch(setSelectedConversationId("conv-B"));
    store.dispatch({
      type: "assistantConversations/selectConversation/fulfilled",
      payload: detailFor("conv-B"),
    });

    await store.dispatch(converse({ id: "conv-A", message: "hi", idempotencyKey: "k" }));

    const state = store.getState().assistantConversations;
    expect(state.activeConversation.data?.id).toBe("conv-B");
    expect(state.lastTurnOutcome).toBeNull();
  });

  it("applies when the conversation is selected but its first load has not landed yet", async () => {
    converseMock.mockResolvedValueOnce(detailFor("conv-A"));
    const store = makeStore();
    store.dispatch(setSelectedConversationId("conv-A"));

    await store.dispatch(converse({ id: "conv-A", message: "hi", idempotencyKey: "k" }));

    expect(store.getState().assistantConversations.activeConversation.data?.id).toBe("conv-A");
  });
});

describe("converseInFlight is keyed per conversation", () => {
  it("settling one conversation's send leaves the other's phase in place", async () => {
    let finishA: (value: AssistantConversationDetail) => void = () => undefined;
    converseMock
      .mockImplementationOnce(() => new Promise((resolve) => (finishA = resolve)))
      .mockImplementationOnce(() => new Promise(() => undefined));
    const store = makeStore();

    const pendingA = store.dispatch(converse({ id: "conv-A", message: "a", idempotencyKey: "ka" }));
    store.dispatch(converse({ id: "conv-B", message: "b", idempotencyKey: "kb" }));
    expect(store.getState().assistantConversations.converseInFlight).toEqual({
      "conv-A": "sending",
      "conv-B": "sending",
    });

    finishA(detailFor("conv-A"));
    await pendingA;

    expect(store.getState().assistantConversations.converseInFlight).toEqual({
      "conv-B": "sending",
    });
  });
});
