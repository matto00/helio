import { fireEvent, screen, waitFor } from "@testing-library/react";

import {
  converse as converseRequest,
  createConversation as createConversationRequest,
  getConversation as getConversationRequest,
} from "../services/assistantConversationsService";
import { renderWithStore } from "../../../test/renderWithStore";
import type { AssistantConversationDetail } from "../types";
import { detailOf, summaryOne } from "../test/ActiveConversationPanelFixtures";
import { ActiveConversationPanel } from "./ActiveConversationPanel";

jest.mock("../services/assistantConversationsService", () =>
  require("../test/ActiveConversationPanelMockFactories").assistantConversationsServiceMock(),
);

const getConversationMock = jest.mocked(getConversationRequest);
const createConversationMock = jest.mocked(createConversationRequest);
const converseMock = jest.mocked(converseRequest);

describe("ActiveConversationPanel", () => {
  beforeEach(() => {
    getConversationMock.mockReset();
    createConversationMock.mockReset();
    converseMock.mockReset();
  });

  // HEL-1637 D8 — an older server sends no stopMessage: the generic fallback shows, with no hop count.
  it("falls back to generic text without a hop count when a ceiling stop carries no stopMessage", async () => {
    getConversationMock.mockResolvedValueOnce(detailOf(summaryOne, 0));
    converseMock.mockResolvedValueOnce({
      ...summaryOne,
      transcript: [
        { role: "user", content: [{ blockType: "text", text: "Go" }] },
        {
          role: "assistant",
          content: [{ blockType: "tool_use", id: "tu-9", name: "find", input: { query: "x" } }],
        },
      ],
      hopBudgetExhausted: true,
    } as AssistantConversationDetail);

    renderWithStore(<ActiveConversationPanel />, {
      assistantConversations: { items: [summaryOne], selectedConversationId: "conv-1" },
    });

    await waitFor(() => expect(getConversationMock).toHaveBeenCalledWith("conv-1"));
    fireEvent.change(await screen.findByLabelText("Message"), { target: { value: "Go" } });
    fireEvent.click(screen.getByRole("button", { name: "Send" }));

    expect(
      await screen.findByText("I couldn't finish this in one go. Can you narrow it down?"),
    ).toBeInTheDocument();
    expect(screen.queryByText(/lookups/)).not.toBeInTheDocument();
  });

  // HEL-1637 D8 — a failure-budget stop is a persisted assistant text turn carrying the note.
  it("shows the failure-budget note on the stop message bubble", async () => {
    getConversationMock.mockResolvedValueOnce(detailOf(summaryOne, 0));
    converseMock.mockResolvedValueOnce({
      ...summaryOne,
      transcript: [
        { role: "user", content: [{ blockType: "text", text: "Connect it" }] },
        {
          role: "assistant",
          content: [{ blockType: "text", text: "I couldn't connect to the source after 3 tries." }],
        },
      ],
      stopReason: "failure_budget",
      stopMessage: "I couldn't connect to the source after 3 tries.",
    } as AssistantConversationDetail);

    renderWithStore(<ActiveConversationPanel />, {
      assistantConversations: { items: [summaryOne], selectedConversationId: "conv-1" },
    });

    await waitFor(() => expect(getConversationMock).toHaveBeenCalledWith("conv-1"));
    fireEvent.change(await screen.findByLabelText("Message"), { target: { value: "Connect it" } });
    fireEvent.click(screen.getByRole("button", { name: "Send" }));

    expect(await screen.findByText("Stopped after repeated errors")).toBeInTheDocument();
    expect(screen.getByText("I couldn't connect to the source after 3 tries.")).toBeInTheDocument();
  });

  // HEL-667 design.md D5/tasks.md 7.5 — the unaffected-normal-turn case: both signals absent
  // renders the existing, undecorated treatment.
  it("does not decorate a normal turn when neither outcome signal is set", async () => {
    getConversationMock.mockResolvedValueOnce(detailOf(summaryOne, 0));
    const updatedDetail: AssistantConversationDetail = {
      ...summaryOne,
      transcript: [
        { role: "user", content: [{ blockType: "text", text: "What's our revenue?" }] },
        { role: "assistant", content: [{ blockType: "text", text: "Revenue is $42,000." }] },
      ],
    };
    converseMock.mockResolvedValueOnce(updatedDetail);

    renderWithStore(<ActiveConversationPanel />, {
      assistantConversations: { items: [summaryOne], selectedConversationId: "conv-1" },
    });

    await waitFor(() => expect(getConversationMock).toHaveBeenCalledWith("conv-1"));
    const input = await screen.findByLabelText("Message");
    fireEvent.change(input, { target: { value: "What's our revenue?" } });
    fireEvent.click(screen.getByRole("button", { name: "Send" }));

    await waitFor(() => expect(screen.getByText("Revenue is $42,000.")).toBeInTheDocument());
    expect(screen.queryByText("Couldn't finish in one go")).not.toBeInTheDocument();
    expect(screen.queryByText("Asking a follow-up")).not.toBeInTheDocument();
  });

  // HEL-1755: one muted model label per ANSWER GROUP, under its last visible text bubble.
  it("labels each answer group once with the model that answered it", async () => {
    const transcript: AssistantConversationDetail["transcript"] = [
      { role: "user", content: [{ blockType: "text", text: "first question" }] },
      {
        role: "assistant",
        content: [{ blockType: "tool_use", id: "t1", name: "find", input: {} }],
        model: "claude-haiku-5-5",
      },
      {
        role: "user",
        content: [{ blockType: "tool_result", toolUseId: "t1", content: "[]", isError: false }],
      },
      {
        role: "assistant",
        content: [{ blockType: "text", text: "first answer" }],
        model: "claude-haiku-5-5",
      },
      { role: "user", content: [{ blockType: "text", text: "second question" }] },
      {
        role: "assistant",
        content: [{ blockType: "text", text: "second answer" }],
        model: "claude-opus-4-8",
      },
    ];
    getConversationMock.mockResolvedValueOnce({ ...detailOf(summaryOne, 0), transcript });
    renderWithStore(<ActiveConversationPanel />, {
      assistantConversations: { items: [summaryOne], selectedConversationId: "conv-1" },
      assistantModels: {
        status: "succeeded",
        data: {
          models: [{ id: "claude-haiku-5-5", label: "Haiku 5.5", betaWeight: 1 }],
          serverDefault: { id: "claude-opus-4-8" },
          defaultModel: { id: "claude-opus-4-8" },
        },
      },
    });

    await screen.findByText("second answer");
    const labels = screen.getAllByTestId("message-turn-model").map((n) => n.textContent);
    // Catalog label for Haiku; the raw id for a model the catalog does not know.
    expect(labels).toEqual(["Haiku 5.5", "claude-opus-4-8"]);
  });

  // HEL-665 (reopened composer ticket) tasks.md 6.8 — sending with NO conversation selected
  // creates one, explicitly selects it (design-gate round-1 fix), and converses against it in one
  // action -- the new conversation becomes the active selection, showing the sent message and its
  // response. The auto-select GET the newly-selected id triggers is left deliberately unresolved
  // here (skeptic round-2's documented benign near-concurrency, tasks.md 6.10) so this test
  // deterministically exercises the converse response alone.
  it("creates a conversation and sends to it when none is currently selected", async () => {
    createConversationMock.mockResolvedValueOnce({
      id: "new-conv",
      title: "New conversation",
      pinned: false,
      updatedAt: "2026-08-01T00:00:00Z",
      transcript: [],
    });
    getConversationMock.mockReturnValueOnce(new Promise(() => {})); // never resolves
    const newConversationDetail: AssistantConversationDetail = {
      id: "new-conv",
      title: "New conversation",
      pinned: false,
      updatedAt: "2026-08-01T00:01:00Z",
      transcript: [
        { role: "user", content: [{ blockType: "text", text: "Hello there" }] },
        { role: "assistant", content: [{ blockType: "text", text: "Hi! How can I help?" }] },
      ],
    };
    converseMock.mockResolvedValueOnce(newConversationDetail);

    const { store } = renderWithStore(<ActiveConversationPanel />, {
      assistantConversations: { items: [] },
    });

    const input = screen.getByLabelText("Message");
    fireEvent.change(input, { target: { value: "Hello there" } });
    fireEvent.click(screen.getByRole("button", { name: "Send" }));

    await waitFor(() => expect(createConversationMock).toHaveBeenCalledWith({}));
    await waitFor(() =>
      expect(store.getState().assistantConversations.selectedConversationId).toBe("new-conv"),
    );
    // HEL-698 — MessageComposer now always sends a client-generated idempotency key.
    await waitFor(() =>
      expect(converseMock).toHaveBeenCalledWith(
        "new-conv",
        "Hello there",
        expect.any(String),
        undefined,
      ),
    );
    await waitFor(() => expect(screen.getByText("Hello there")).toBeInTheDocument());
    expect(screen.getByText("Hi! How can I help?")).toBeInTheDocument();
  });

  // HEL-665 (reopened composer ticket) tasks.md 6.9 — a failed converse call surfaces a visible
  // error, never a silent failure, and does NOT clear the typed input so the user can retry
  // without retyping.
  it("shows a visible error and preserves the typed input when converse fails", async () => {
    getConversationMock.mockResolvedValueOnce(detailOf(summaryOne, 0));
    converseMock.mockRejectedValueOnce(new Error("Claude API error (502): upstream unavailable"));

    renderWithStore(<ActiveConversationPanel />, {
      assistantConversations: { items: [summaryOne], selectedConversationId: "conv-1" },
    });

    await waitFor(() => expect(getConversationMock).toHaveBeenCalledWith("conv-1"));

    const input = await screen.findByLabelText("Message");
    fireEvent.change(input, { target: { value: "Trigger a failure" } });
    fireEvent.click(screen.getByRole("button", { name: "Send" }));

    await waitFor(() =>
      expect(screen.getByText("Claude API error (502): upstream unavailable")).toBeInTheDocument(),
    );
    expect((input as HTMLTextAreaElement).value).toBe("Trigger a failure");
  });

  // HEL-703 tasks.md 6.7 (design.md D9) — MessageComposer switches on the converse rejectValue's
  // `code`, rendering a distinct, actionable message per code; the transcript stays visible in
  // both cases (the composer error is an ADDITION below the transcript, never a panel swap).
  it("renders a distinct daily-limit notice (transcript still visible) on CHAT_LIMIT_REACHED", async () => {
    getConversationMock.mockResolvedValueOnce(detailOf(summaryOne, 1));
    converseMock.mockRejectedValueOnce(
      Object.assign(new Error("Too Many Requests"), {
        isAxiosError: true,
        response: {
          data: {
            code: "CHAT_LIMIT_REACHED",
            message: "Daily chat message limit reached (1).",
            limit: 1,
          },
        },
      }),
    );

    renderWithStore(<ActiveConversationPanel />, {
      assistantConversations: { items: [summaryOne], selectedConversationId: "conv-1" },
    });

    await waitFor(() => expect(getConversationMock).toHaveBeenCalledWith("conv-1"));
    const input = await screen.findByLabelText("Message");
    fireEvent.change(input, { target: { value: "One more please" } });
    fireEvent.click(screen.getByRole("button", { name: "Send" }));

    await waitFor(() => expect(screen.getByText(/Daily chat limit reached/)).toBeInTheDocument());
    expect(screen.getByText(/resets at the start of the next UTC day/)).toBeInTheDocument();
    // The raw server message is NOT what's shown -- a distinct, composer-authored notice is.
    expect(screen.queryByText("Daily chat message limit reached (1).")).not.toBeInTheDocument();
    // The existing transcript (message count) is still visible underneath the composer.
    expect(screen.getByTestId("active-conversation-message-count")).toHaveTextContent("1 messages");
  });

  it("renders an inline access-revoked message on TIER_FORBIDDEN (stale-tier edge)", async () => {
    getConversationMock.mockResolvedValueOnce(detailOf(summaryOne, 0));
    converseMock.mockRejectedValueOnce(
      Object.assign(new Error("Forbidden"), {
        isAxiosError: true,
        response: { data: { code: "TIER_FORBIDDEN", message: "Chat access is limited." } },
      }),
    );

    renderWithStore(<ActiveConversationPanel />, {
      assistantConversations: { items: [summaryOne], selectedConversationId: "conv-1" },
    });

    await waitFor(() => expect(getConversationMock).toHaveBeenCalledWith("conv-1"));
    const input = await screen.findByLabelText("Message");
    fireEvent.change(input, { target: { value: "Still trying" } });
    fireEvent.click(screen.getByRole("button", { name: "Send" }));

    await waitFor(() =>
      expect(screen.getByText(/Chat access has changed for your account/)).toBeInTheDocument(),
    );
    // The raw server message is NOT what's shown -- a distinct, composer-authored notice is.
    expect(screen.queryByText("Chat access is limited.")).not.toBeInTheDocument();
  });

  // HEL-703 tasks.md 6.6 (design.md D9) — tier gating.
  describe("tier gating", () => {
    function userWithTier(tier: "free" | "beta" | "owner") {
      return {
        id: `user-${tier}`,
        email: `${tier}@test.local`,
        displayName: null,
        avatarUrl: null,
        createdAt: "2026-01-01T00:00:00Z",
        tier,
      };
    }

    it("a free-tier user sees a request-access state -- no composer, no raw error, no conversation fetch", () => {
      renderWithStore(<ActiveConversationPanel />, {
        auth: { currentUser: userWithTier("free") },
        assistantConversations: { items: [summaryOne], selectedConversationId: "conv-1" },
      });

      expect(screen.getByText("Assistant access is limited")).toBeInTheDocument();
      expect(
        screen.getByText(
          "Assistant access is limited during this rollout. Request access in Settings.",
        ),
      ).toBeInTheDocument();
      expect(screen.queryByLabelText("Message")).not.toBeInTheDocument();
      // F-017: the locked state used to be a dead end with no way out; it now carries a real CTA
      // into the self-serve request flow (the only button this state renders).
      expect(screen.getAllByRole("button")).toHaveLength(1);
      expect(
        screen.getByRole("button", { name: "Request access in Settings" }),
      ).toBeInTheDocument();
      expect(getConversationMock).not.toHaveBeenCalled();
    });

    it("a beta-tier user sees the normal panel (composer, no request-access state)", () => {
      renderWithStore(<ActiveConversationPanel />, {
        auth: { currentUser: userWithTier("beta") },
        assistantConversations: { items: [] },
      });

      expect(screen.queryByText("Assistant access is limited")).not.toBeInTheDocument();
      expect(screen.getByText("No conversations yet")).toBeInTheDocument();
      expect(screen.getByLabelText("Message")).toBeInTheDocument();
    });

    it("an owner-tier user sees the normal panel (composer, no request-access state)", () => {
      renderWithStore(<ActiveConversationPanel />, {
        auth: { currentUser: userWithTier("owner") },
        assistantConversations: { items: [] },
      });

      expect(screen.queryByText("Assistant access is limited")).not.toBeInTheDocument();
      expect(screen.getByText("No conversations yet")).toBeInTheDocument();
      expect(screen.getByLabelText("Message")).toBeInTheDocument();
    });
  });
});
