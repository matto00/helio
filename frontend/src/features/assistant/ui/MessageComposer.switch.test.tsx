import { act, fireEvent, screen } from "@testing-library/react";
import { AxiosError } from "axios";

import {
  converse as converseRequest,
  createConversation as createConversationRequest,
  getConversation as getConversationRequest,
} from "../services/assistantConversationsService";
import { renderWithStore } from "../../../test/renderWithStore";
import { MessageComposer } from "./MessageComposer";

jest.mock("../services/assistantConversationsService", () => ({
  createConversation: jest.fn(),
  converse: jest.fn(),
  getConversation: jest.fn(),
}));

const converseMock = jest.mocked(converseRequest);
const getConversationMock = jest.mocked(getConversationRequest);

const staleDetail = {
  id: "conv-1",
  title: "c",
  pinned: false,
  updatedAt: "2026-12-14T00:00:00Z",
  transcript: [],
  lastIdempotencyKey: "older",
};

const textarea = () => screen.getByLabelText("Message") as HTMLTextAreaElement;

// HEL-2038 evaluation cycle 1: the composer is one mounted instance across conversation switches, so a send (and its
// cut-off recovery) started for conv-1 must not lock conv-2's composer or write its error there.
describe("MessageComposer: switching conversations during a cut-off send", () => {
  beforeEach(() => {
    jest.resetAllMocks();
    jest.useFakeTimers();
    converseMock.mockRejectedValueOnce(new AxiosError("Network Error", "ERR_NETWORK"));
    getConversationMock.mockResolvedValue(staleDetail);
  });
  afterEach(() => jest.useRealTimers());

  async function startCutOffSendOnConv1() {
    const view = renderWithStore(<MessageComposer conversationId="conv-1" />);
    fireEvent.change(textarea(), { target: { value: "build" } });
    fireEvent.click(screen.getByRole("button", { name: "Send" }));
    await act(async () => {
      await jest.advanceTimersByTimeAsync(1);
    });
    expect(screen.getByText("The assistant is still working…")).toBeInTheDocument();
    return view;
  }

  it("leaves conv-2 usable and free of conv-1's working state and error", async () => {
    const { rerender, container } = await startCutOffSendOnConv1();

    rerender(<MessageComposer conversationId="conv-2" />);
    await act(async () => {
      await jest.advanceTimersByTimeAsync(10);
    });
    expect(textarea().disabled).toBe(false);
    expect(screen.queryByRole("status")).toBeNull();

    await act(async () => {
      await jest.advanceTimersByTimeAsync(310_000);
    });
    expect(container.querySelector(".inline-error")).toBeNull();
    expect(textarea().disabled).toBe(false);
  });

  it("shows conv-1 as still working when the user switches back to it", async () => {
    const { rerender } = await startCutOffSendOnConv1();

    rerender(<MessageComposer conversationId="conv-2" />);
    rerender(<MessageComposer conversationId="conv-1" />);
    await act(async () => {
      await jest.advanceTimersByTimeAsync(10);
    });
    expect(screen.getByText("The assistant is still working…")).toBeInTheDocument();
    expect(textarea().disabled).toBe(true);
  });

  // Evaluation cycle 2, change request 1: conv-1's send settling must not unlock a New-chat send still being created.
  it("keeps a New-chat send locked while it creates its conversation, after another send settles", async () => {
    jest.mocked(createConversationRequest).mockImplementation(() => new Promise(() => {}));
    const { rerender } = await startCutOffSendOnConv1();

    rerender(<MessageComposer conversationId={null} />);
    fireEvent.change(textarea(), { target: { value: "second" } });
    fireEvent.click(screen.getByRole("button", { name: "Send" }));
    await act(async () => {
      await jest.advanceTimersByTimeAsync(1);
    });
    expect(textarea().disabled).toBe(true);

    // conv-1's recovery gives up inside this window, settling its send.
    await act(async () => {
      await jest.advanceTimersByTimeAsync(310_000);
    });
    expect(textarea().disabled).toBe(true);
  });

  // Evaluation cycle 2, change request 2: a recovered conv-1 reply must not wipe the draft typed in conv-2.
  it("keeps conv-2's draft when conv-1's send succeeds after the switch", async () => {
    const { rerender } = await startCutOffSendOnConv1();
    const sentKey = converseMock.mock.calls[0][2];
    getConversationMock.mockResolvedValue({ ...staleDetail, lastIdempotencyKey: sentKey });

    rerender(<MessageComposer conversationId="conv-2" />);
    fireEvent.change(textarea(), { target: { value: "my conv-2 draft" } });
    await act(async () => {
      await jest.advanceTimersByTimeAsync(4_000);
    });
    expect(textarea().value).toBe("my conv-2 draft");
  });
});
