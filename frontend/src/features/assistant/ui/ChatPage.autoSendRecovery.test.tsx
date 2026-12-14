// HEL-2038 D6 — the palette auto-send path (no composer `sending` state of its own) must get the same working
// indicator and the same recovery as the composer, and must never end in a bare "Network Error".

import { act, screen } from "@testing-library/react";
import { AxiosError } from "axios";
import { Navigate, Route, Routes } from "react-router-dom";

import {
  converse as converseRequest,
  createConversation as createConversationRequest,
  getConversation as getConversationRequest,
  listConversations as listConversationsRequest,
} from "../services/assistantConversationsService";
import { renderWithStore } from "../../../test/renderWithStore";
import { ChatPage } from "./ChatPage";

jest.mock("../services/assistantConversationsService", () => ({
  listConversations: jest.fn(),
  getConversation: jest.fn(),
  updateConversation: jest.fn(),
  createConversation: jest.fn(),
  converse: jest.fn(),
}));

const createMock = jest.mocked(createConversationRequest);
const converseMock = jest.mocked(converseRequest);
const getMock = jest.mocked(getConversationRequest);
const listMock = jest.mocked(listConversationsRequest);

const created = {
  id: "new-1",
  title: "Why did revenue dip",
  pinned: false,
  updatedAt: "2026-12-14T00:00:00Z",
  transcript: [],
} as never;

const withReply = (key: string | undefined) =>
  ({
    id: "new-1",
    title: "Why did revenue dip",
    pinned: false,
    updatedAt: "2026-12-14T00:00:01Z",
    transcript: [
      { role: "assistant", content: [{ blockType: "text", text: "Revenue dipped in May." }] },
    ],
    lastIdempotencyKey: key,
  }) as never;

function renderHandoff() {
  return renderWithStore(
    <Routes>
      <Route
        path="/"
        element={
          <Navigate to="/chat" replace state={{ draft: "why did revenue dip", autoSend: true }} />
        }
      />
      <Route path="/chat" element={<ChatPage />} />
    </Routes>,
    {
      auth: {
        status: "authenticated",
        currentUser: {
          id: "u1",
          email: "a@b.c",
          displayName: null,
          avatarUrl: null,
          createdAt: "2026-01-01T00:00:00Z",
          tier: "beta",
        },
      },
    },
  );
}

describe("ChatPage palette auto-send — cut-off recovery (HEL-2038)", () => {
  beforeEach(() => {
    jest.resetAllMocks();
    jest.useFakeTimers();
    listMock.mockResolvedValue([]);
    createMock.mockResolvedValue(created);
  });

  afterEach(() => {
    jest.useRealTimers();
  });

  it("shows the working indicator, then the saved reply, from one converse request and no error", async () => {
    converseMock.mockRejectedValueOnce(new AxiosError("Network Error", "ERR_NETWORK"));
    getMock
      .mockResolvedValueOnce(withReply("older"))
      .mockResolvedValueOnce(withReply("older"))
      .mockImplementation(async () => withReply(String(converseMock.mock.calls[0][2])));

    const { container } = renderHandoff();
    await act(async () => {
      await jest.advanceTimersByTimeAsync(1);
    });
    expect(screen.getByText("The assistant is still working…")).toBeInTheDocument();
    expect(screen.getByLabelText("Message")).toBeDisabled();

    await act(async () => {
      await jest.advanceTimersByTimeAsync(10_000);
    });

    expect(converseMock).toHaveBeenCalledTimes(1);
    expect(screen.getByText("Revenue dipped in May.")).toBeInTheDocument();
    expect(screen.queryByText("The assistant is still working…")).not.toBeInTheDocument();
    expect(container.querySelector(".inline-error")).toBeNull();
  });

  it("ends with the window-ended copy, not a bare Network Error, when the reply never lands", async () => {
    converseMock.mockRejectedValueOnce(new AxiosError("Network Error", "ERR_NETWORK"));
    getMock.mockResolvedValue(withReply("older"));

    renderHandoff();
    await act(async () => {
      await jest.advanceTimersByTimeAsync(310_000);
    });

    expect(screen.getByText(/The assistant is taking longer than expected/)).toBeInTheDocument();
    expect(screen.queryByText("Network Error")).not.toBeInTheDocument();
  });
});
