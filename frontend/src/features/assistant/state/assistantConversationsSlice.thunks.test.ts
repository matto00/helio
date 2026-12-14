// Per-thunk reducer + thunk sub-suites — matches other feature slices' test
// structure.

import {
  assistantConversationsReducer,
  converse,
  fetchConversations,
  renameConversation,
  selectConversation,
  setConversationModel,
  setPendingModel,
  setSelectedConversationId,
  startNewConversation,
  togglePinned,
} from "./assistantConversationsSlice";
import * as assistantConversationsService from "../services/assistantConversationsService";
import type { AssistantConversationDetail } from "../types";
import { detail, summary } from "../test/assistantConversationsSliceFixtures";

jest.mock("../services/assistantConversationsService", () =>
  require("../test/assistantConversationsSliceMockFactories").assistantConversationsServiceMock(),
);

const listConversationsMock = jest.mocked(assistantConversationsService.listConversations);
const getConversationMock = jest.mocked(assistantConversationsService.getConversation);
const updateConversationMock = jest.mocked(assistantConversationsService.updateConversation);
const converseMock = jest.mocked(assistantConversationsService.converse);

beforeEach(() => {
  jest.resetAllMocks();
});

describe("fetchConversations thunk", () => {
  it("dispatches fulfilled with the conversation list on success", async () => {
    listConversationsMock.mockResolvedValueOnce([summary]);

    const dispatch = jest.fn();
    const thunk = fetchConversations();
    await thunk(dispatch, jest.fn(), undefined);

    const calls = dispatch.mock.calls as Array<[{ type: string; payload?: unknown }]>;
    const fulfilledCall = calls.find(
      ([action]) => action.type === "assistantConversations/fetchConversations/fulfilled",
    );
    expect(fulfilledCall?.[0].payload).toEqual([summary]);
  });

  it("dispatches rejected on service error", async () => {
    listConversationsMock.mockRejectedValueOnce(new Error("network error"));

    const dispatch = jest.fn();
    const thunk = fetchConversations();
    await thunk(dispatch, jest.fn(), undefined);

    const calls = dispatch.mock.calls as Array<[{ type: string }]>;
    expect(
      calls.some(
        ([action]) => action.type === "assistantConversations/fetchConversations/rejected",
      ),
    ).toBe(true);
  });
});

describe("selectConversation thunk", () => {
  it("calls getConversation with the given id", async () => {
    getConversationMock.mockResolvedValueOnce(detail);

    const dispatch = jest.fn();
    const thunk = selectConversation("conv-1");
    await thunk(dispatch, jest.fn(), undefined);

    expect(getConversationMock).toHaveBeenCalledWith("conv-1");
  });
});

describe("togglePinned thunk", () => {
  it("calls updateConversation with the id and pinned flag", async () => {
    updateConversationMock.mockResolvedValueOnce({ ...summary, pinned: true });

    const dispatch = jest.fn();
    const thunk = togglePinned({ id: "conv-1", pinned: true });
    await thunk(dispatch, jest.fn(), undefined);

    expect(updateConversationMock).toHaveBeenCalledWith("conv-1", { pinned: true });
  });
});

describe("renameConversation thunk", () => {
  it("calls updateConversation with the id and title", async () => {
    updateConversationMock.mockResolvedValueOnce({ ...summary, title: "Renamed conversation" });

    const dispatch = jest.fn();
    const thunk = renameConversation({ id: "conv-1", title: "Renamed conversation" });
    await thunk(dispatch, jest.fn(), undefined);

    expect(updateConversationMock).toHaveBeenCalledWith("conv-1", {
      title: "Renamed conversation",
    });
  });

  it("dispatches rejected with the server's message on service error", async () => {
    updateConversationMock.mockRejectedValueOnce(new Error("Title already in use."));

    const dispatch = jest.fn();
    const thunk = renameConversation({ id: "conv-1", title: "Renamed conversation" });
    await thunk(dispatch, jest.fn(), undefined);

    const calls = dispatch.mock.calls as Array<[{ type: string; payload?: unknown }]>;
    const rejectedCall = calls.find(
      ([action]) => action.type === "assistantConversations/renameConversation/rejected",
    );
    expect(rejectedCall?.[0].payload).toBe("Title already in use.");
  });
});

describe("converse thunk", () => {
  it("calls the converse service function with the id and message", async () => {
    converseMock.mockResolvedValueOnce(detail);

    const dispatch = jest.fn();
    const thunk = converse({ id: "conv-1", message: "Hello" });
    await thunk(dispatch, jest.fn(), undefined);

    expect(converseMock).toHaveBeenCalledWith("conv-1", "Hello", undefined, undefined);
  });

  // HEL-698 design.md D6 — the idempotencyKey arg is threaded straight through.
  it("calls the converse service function with the given idempotencyKey", async () => {
    converseMock.mockResolvedValueOnce(detail);

    const dispatch = jest.fn();
    const thunk = converse({ id: "conv-1", message: "Hello", idempotencyKey: "key-1" });
    await thunk(dispatch, jest.fn(), undefined);

    expect(converseMock).toHaveBeenCalledWith("conv-1", "Hello", "key-1", undefined);
  });

  // HEL-703 design.md D9 — the rejectValue widened from a plain `string` to `{ code?, message,
  // limit? }`; a generic (non-tier) failure still carries just `message`, unchanged in content.
  it("dispatches rejected with a fallback message (no code) on a generic service error", async () => {
    converseMock.mockRejectedValueOnce(new Error("network error"));

    const dispatch = jest.fn();
    const thunk = converse({ id: "conv-1", message: "Hello" });
    await thunk(dispatch, jest.fn(), undefined);

    const calls = dispatch.mock.calls as Array<[{ type: string; payload?: unknown }]>;
    const rejectedCall = calls.find(
      ([action]) => action.type === "assistantConversations/converse/rejected",
    );
    expect(rejectedCall?.[0].payload).toEqual({ message: "network error" });
  });

  // HEL-703 tasks.md 6.7 (design.md D7/D9) — a real 429 CHAT_LIMIT_REACHED response surfaces its
  // code and configured limit on the rejectValue, for MessageComposer to switch on.
  it("dispatches rejected with code=CHAT_LIMIT_REACHED and the configured limit on a 429 response", async () => {
    const axiosError = Object.assign(new Error("Too Many Requests"), {
      isAxiosError: true,
      response: {
        data: {
          code: "CHAT_LIMIT_REACHED",
          message: "Daily chat message limit reached (5 messages).",
          limit: 5,
        },
      },
    });
    converseMock.mockRejectedValueOnce(axiosError);

    const dispatch = jest.fn();
    const thunk = converse({ id: "conv-1", message: "Hello" });
    await thunk(dispatch, jest.fn(), undefined);

    const calls = dispatch.mock.calls as Array<[{ type: string; payload?: unknown }]>;
    const rejectedCall = calls.find(
      ([action]) => action.type === "assistantConversations/converse/rejected",
    );
    expect(rejectedCall?.[0].payload).toEqual({
      code: "CHAT_LIMIT_REACHED",
      message: "Daily chat message limit reached (5 messages).",
      limit: 5,
    });
  });

  // HEL-703 tasks.md 6.7 (design.md D7/D9) — a real 403 TIER_FORBIDDEN response (stale-tier edge)
  // surfaces its code with no `limit`.
  it("dispatches rejected with code=TIER_FORBIDDEN and no limit on a 403 response", async () => {
    const axiosError = Object.assign(new Error("Forbidden"), {
      isAxiosError: true,
      response: {
        data: {
          code: "TIER_FORBIDDEN",
          message: "Chat access is limited during this rollout.",
        },
      },
    });
    converseMock.mockRejectedValueOnce(axiosError);

    const dispatch = jest.fn();
    const thunk = converse({ id: "conv-1", message: "Hello" });
    await thunk(dispatch, jest.fn(), undefined);

    const calls = dispatch.mock.calls as Array<[{ type: string; payload?: unknown }]>;
    const rejectedCall = calls.find(
      ([action]) => action.type === "assistantConversations/converse/rejected",
    );
    expect(rejectedCall?.[0].payload).toEqual({
      code: "TIER_FORBIDDEN",
      message: "Chat access is limited during this rollout.",
    });
  });

  // HEL-698 design.md D6 — rejection reconciliation via a follow-up GET.
  describe("rejection reconciliation (HEL-698)", () => {
    it("a matching lastIdempotencyKey on the reconciliation fetch fulfills with the fetched detail", async () => {
      converseMock.mockRejectedValueOnce(new Error("network error"));
      const reconciledDetail: AssistantConversationDetail = {
        ...detail,
        lastIdempotencyKey: "key-1",
      };
      getConversationMock.mockResolvedValueOnce(reconciledDetail);

      const dispatch = jest.fn();
      const thunk = converse({ id: "conv-1", message: "Hello", idempotencyKey: "key-1" });
      await thunk(dispatch, jest.fn(), undefined);

      expect(getConversationMock).toHaveBeenCalledWith("conv-1");
      const calls = dispatch.mock.calls as Array<[{ type: string; payload?: unknown }]>;
      const fulfilledCall = calls.find(
        ([action]) => action.type === "assistantConversations/converse/fulfilled",
      );
      expect(fulfilledCall?.[0].payload).toEqual(reconciledDetail);
    });

    it("a non-matching lastIdempotencyKey on the reconciliation fetch still rejects with the original error", async () => {
      converseMock.mockRejectedValueOnce(new Error("network error"));
      getConversationMock.mockResolvedValueOnce({
        ...detail,
        lastIdempotencyKey: "some-other-key",
      });

      const dispatch = jest.fn();
      const thunk = converse({ id: "conv-1", message: "Hello", idempotencyKey: "key-1" });
      await thunk(dispatch, jest.fn(), undefined);

      const calls = dispatch.mock.calls as Array<[{ type: string; payload?: unknown }]>;
      const rejectedCall = calls.find(
        ([action]) => action.type === "assistantConversations/converse/rejected",
      );
      // HEL-698/HEL-703 merge reconciliation: the rejection payload is the SAME
      // `ConverseErrorPayload` object shape every other rejection path uses (this thunk's
      // rejectValue was widened from a plain string to `{ code?, message, limit? }` by HEL-703,
      // after this reconciliation logic was originally written against a string rejectValue) —
      // a non-matching reconciliation just falls through to the original rejection unchanged.
      expect(rejectedCall?.[0].payload).toEqual({ message: "network error" });
    });

    it("a failed reconciliation fetch itself still rejects with the original error", async () => {
      converseMock.mockRejectedValueOnce(new Error("network error"));
      getConversationMock.mockRejectedValueOnce(new Error("reconciliation fetch failed"));

      const dispatch = jest.fn();
      const thunk = converse({ id: "conv-1", message: "Hello", idempotencyKey: "key-1" });
      await thunk(dispatch, jest.fn(), undefined);

      const calls = dispatch.mock.calls as Array<[{ type: string; payload?: unknown }]>;
      const rejectedCall = calls.find(
        ([action]) => action.type === "assistantConversations/converse/rejected",
      );
      expect(rejectedCall?.[0].payload).toEqual({ message: "network error" });
    });
  });
});

// HEL-1755 D10 — the composer picker's slice behaviour.
describe("model selection (HEL-1755)", () => {
  const withActive = (model: string | null, effectiveModel: string) =>
    assistantConversationsReducer(
      undefined,
      selectConversation.fulfilled({ ...detail, model, effectiveModel }, "req", "conv-1"),
    );
  const arg = {
    id: "conv-1",
    model: "claude-opus-5-5",
    optimisticEffective: "claude-opus-5-5",
    previous: { model: null, effectiveModel: "claude-opus-4-8" },
  };

  it("applies the pick optimistically on pending", () => {
    const next = assistantConversationsReducer(
      withActive(null, "claude-opus-4-8"),
      setConversationModel.pending("req", arg),
    );
    expect(next.activeConversation.data).toMatchObject({
      model: "claude-opus-5-5",
      effectiveModel: "claude-opus-5-5",
    });
  });

  it("restores the previous values and records the error on rejection", () => {
    const pending = assistantConversationsReducer(
      withActive(null, "claude-opus-4-8"),
      setConversationModel.pending("req", arg),
    );
    const next = assistantConversationsReducer(
      pending,
      setConversationModel.rejected(null, "req", arg, "Failed to change the model."),
    );
    expect(next.activeConversation.data).toMatchObject({
      model: null,
      effectiveModel: "claude-opus-4-8",
    });
    expect(next.modelError).toBe("Failed to change the model.");
  });

  it("takes the server's model and effectiveModel on fulfillment, in the list row too", () => {
    const withItem = assistantConversationsReducer(
      withActive(null, "claude-opus-4-8"),
      fetchConversations.fulfilled([summary], "req"),
    );
    const next = assistantConversationsReducer(
      withItem,
      setConversationModel.fulfilled(
        { ...summary, model: null, effectiveModel: "claude-sonnet-5-5" },
        "req",
        { ...arg, model: null },
      ),
    );
    expect(next.activeConversation.data?.effectiveModel).toBe("claude-sonnet-5-5");
    expect(next.items[0].effectiveModel).toBe("claude-sonnet-5-5");
  });

  it("forgets a model-change error when another conversation loads or a new chat starts", () => {
    const failed = assistantConversationsReducer(
      withActive(null, "claude-opus-4-8"),
      setConversationModel.rejected(null, "req", arg, "Failed to change the model."),
    );
    expect(failed.modelError).not.toBeNull();
    expect(
      assistantConversationsReducer(failed, selectConversation.pending("req2", "conv-2"))
        .modelError,
    ).toBeNull();
    expect(assistantConversationsReducer(failed, startNewConversation()).modelError).toBeNull();
  });

  it("holds the pre-conversation pick until a send lands or New chat starts", () => {
    const picked = assistantConversationsReducer(
      assistantConversationsReducer(undefined, setSelectedConversationId("conv-1")),
      setPendingModel("claude-opus-5-5"),
    );
    expect(picked.pendingModel).toBe("claude-opus-5-5");
    const sent = assistantConversationsReducer(
      picked,
      converse.fulfilled(detail, "req", { id: "conv-1", message: "m" }),
    );
    expect(sent.pendingModel).toBeNull();
    const again = assistantConversationsReducer(
      assistantConversationsReducer(undefined, setPendingModel("claude-opus-5-5")),
      startNewConversation(),
    );
    expect(again.pendingModel).toBeNull();
  });
});
