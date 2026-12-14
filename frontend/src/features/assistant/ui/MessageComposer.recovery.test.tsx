// HEL-2038 D6/D7 — the composer's working indicator and lock come from slice state (so the palette auto-send gets
// them too), every converse error code has its own copy, and a bare "Network Error" never reaches the user.

import { act, fireEvent, screen } from "@testing-library/react";
import { AxiosError } from "axios";

import {
  converse as converseRequest,
  getConversation as getConversationRequest,
} from "../services/assistantConversationsService";
import { renderWithStore } from "../../../test/renderWithStore";
import { bumpSessionEpoch } from "../../../shared/session/sessionEpoch";
import type { AssistantConversationDetail } from "../types";
import { composerErrorMessage, MessageComposer } from "./MessageComposer";

jest.mock("../services/assistantConversationsService", () => ({
  createConversation: jest.fn(),
  converse: jest.fn(),
  getConversation: jest.fn(),
}));

const converseMock = jest.mocked(converseRequest);
const getConversationMock = jest.mocked(getConversationRequest);

function detailWithKey(key: string | undefined): AssistantConversationDetail {
  return {
    id: "conv-1",
    title: "Chat",
    pinned: false,
    updatedAt: "2026-12-14T00:00:00Z",
    transcript: [{ role: "assistant", content: [{ blockType: "text", text: "Built it." }] }],
    lastIdempotencyKey: key,
  };
}

function cutOff(): AxiosError {
  return new AxiosError("Network Error", "ERR_NETWORK");
}

describe("composerErrorMessage — per-code copy (D7)", () => {
  it("explains a recovery window that ended without claiming failure", () => {
    expect(composerErrorMessage({ code: "CONVERSE_RECOVERY_EXPIRED", message: "x" })).toBe(
      "The assistant is taking longer than expected. If it finishes, the reply will appear when you reopen this conversation.",
    );
  });

  it("explains an unreachable server and tells the user to check their connection", () => {
    expect(composerErrorMessage({ code: "CONVERSE_UNREACHABLE", message: "x" })).toBe(
      "We couldn't reach Helio to check on this reply. Check your connection, then reopen this conversation.",
    );
  });

  it("keeps the existing tier and limit copy and a server's own message", () => {
    expect(composerErrorMessage({ code: "CHAT_LIMIT_REACHED", message: "x" })).toMatch(
      /^Daily chat limit reached/,
    );
    expect(composerErrorMessage({ code: "TIER_FORBIDDEN", message: "x" })).toMatch(
      /^Chat access has changed/,
    );
    expect(composerErrorMessage({ message: "Claude API error (500)" })).toBe(
      "Claude API error (500)",
    );
  });

  it("never shows a bare Network Error or an empty message", () => {
    const expected = "Something went wrong sending this message. Try again.";
    expect(composerErrorMessage({ message: "Network Error" })).toBe(expected);
    expect(composerErrorMessage({ message: "" })).toBe(expected);
    expect(composerErrorMessage("Network Error")).toBe(expected);
  });

  it("shows nothing for a session change", () => {
    expect(composerErrorMessage({ code: "SESSION_CHANGED", message: "x" })).toBe("");
  });
});

describe("MessageComposer — working indicator and lock from slice state", () => {
  beforeEach(() => {
    jest.resetAllMocks();
  });

  it("shows 'still working' and locks input and Send while the conversation is recovering", () => {
    renderWithStore(<MessageComposer conversationId="conv-1" />, {
      assistantConversations: { converseInFlight: { "conv-1": "recovering" } },
    });

    expect(screen.getByText("The assistant is still working…")).toBeInTheDocument();
    expect(screen.getByLabelText("Message")).toBeDisabled();
    expect(screen.getByRole("button", { name: "Send" })).toBeDisabled();
  });

  it("shows 'Sending…' and locks when ANOTHER send path (the palette) has the conversation in flight", () => {
    renderWithStore(<MessageComposer conversationId="conv-1" />, {
      assistantConversations: { converseInFlight: { "conv-1": "sending" } },
    });

    expect(screen.getByText("Sending…")).toBeInTheDocument();
    expect(screen.getByLabelText("Message")).toBeDisabled();
  });

  it("is not locked by a different conversation's in-flight send", () => {
    renderWithStore(<MessageComposer conversationId="conv-1" />, {
      assistantConversations: { converseInFlight: { "conv-2": "recovering" } },
    });

    expect(screen.queryByText("The assistant is still working…")).not.toBeInTheDocument();
    expect(screen.getByLabelText("Message")).toBeEnabled();
  });
});

describe("MessageComposer — a cut-off send recovers without an error (fake timers)", () => {
  beforeEach(() => {
    jest.resetAllMocks();
    jest.useFakeTimers();
  });

  afterEach(() => {
    jest.useRealTimers();
  });

  it("shows the working indicator, then clears the input with no error, after one converse request", async () => {
    converseMock.mockRejectedValueOnce(cutOff());
    getConversationMock
      .mockResolvedValueOnce(detailWithKey("older"))
      .mockResolvedValueOnce(detailWithKey("older"))
      .mockImplementation(async () => detailWithKey(String(converseMock.mock.calls[0][2])));

    const { container } = renderWithStore(<MessageComposer conversationId="conv-1" />);
    const input = screen.getByLabelText("Message");
    fireEvent.change(input, { target: { value: "build a dashboard" } });
    fireEvent.click(screen.getByRole("button", { name: "Send" }));

    await act(async () => {
      await jest.advanceTimersByTimeAsync(1);
    });
    expect(screen.getByText("The assistant is still working…")).toBeInTheDocument();

    await act(async () => {
      await jest.advanceTimersByTimeAsync(10_000);
    });

    expect(converseMock).toHaveBeenCalledTimes(1);
    expect((input as HTMLTextAreaElement).value).toBe("");
    expect(container.querySelector(".inline-error")).toBeNull();
    expect(screen.queryByText(/Network Error/)).not.toBeInTheDocument();
  });

  it("shows the window-ended copy, never a bare Network Error, when the reply never lands", async () => {
    converseMock.mockRejectedValueOnce(cutOff());
    getConversationMock.mockResolvedValue(detailWithKey("older"));

    renderWithStore(<MessageComposer conversationId="conv-1" />);
    fireEvent.change(screen.getByLabelText("Message"), { target: { value: "build" } });
    fireEvent.click(screen.getByRole("button", { name: "Send" }));
    await act(async () => {
      await jest.advanceTimersByTimeAsync(310_000);
    });

    expect(
      screen.getByText(
        "The assistant is taking longer than expected. If it finishes, the reply will appear when you reopen this conversation.",
      ),
    ).toBeInTheDocument();
    expect(screen.queryByText("Network Error")).not.toBeInTheDocument();
  });

  it("shows no error text when the session ended during recovery", async () => {
    converseMock.mockRejectedValueOnce(cutOff());
    getConversationMock.mockImplementation(async () => {
      bumpSessionEpoch();
      return detailWithKey("older");
    });

    const { container } = renderWithStore(<MessageComposer conversationId="conv-1" />);
    fireEvent.change(screen.getByLabelText("Message"), { target: { value: "build" } });
    fireEvent.click(screen.getByRole("button", { name: "Send" }));
    await act(async () => {
      await jest.advanceTimersByTimeAsync(10_000);
    });

    expect(container.querySelector(".inline-error")).toBeNull();
  });
});
