// HEL-1875 -- the assistant states once, in plain visible text, that the user is talking to an AI.
import { screen, waitFor } from "@testing-library/react";

import { getConversation as getConversationRequest } from "../services/assistantConversationsService";
import { renderWithStore } from "../../../test/renderWithStore";
import { AI_CONVERSATION_NOTICE } from "../../../shared/ui/AiNotice";
import { detailOf, summaryOne } from "../test/ActiveConversationPanelFixtures";
import { ActiveConversationPanel } from "./ActiveConversationPanel";

jest.mock("../services/assistantConversationsService", () =>
  require("../test/ActiveConversationPanelMockFactories").assistantConversationsServiceMock(),
);

const getConversationMock = jest.mocked(getConversationRequest);

describe("ActiveConversationPanel AI disclosure", () => {
  beforeEach(() => getConversationMock.mockReset());

  it("shows the sentence once in the empty state, visible, above the composer", () => {
    renderWithStore(<ActiveConversationPanel />, { assistantConversations: { items: [] } });
    const notice = screen.getByText(AI_CONVERSATION_NOTICE);
    expect(notice).toBeVisible();
    expect(screen.getAllByText(AI_CONVERSATION_NOTICE)).toHaveLength(1);
    const composer = screen.getByLabelText("Message");
    expect(
      notice.compareDocumentPosition(composer) & Node.DOCUMENT_POSITION_FOLLOWING,
    ).toBeTruthy();
  });

  it("shows the sentence once on a new conversation while others exist", () => {
    renderWithStore(<ActiveConversationPanel />, {
      assistantConversations: { items: [summaryOne], startingNewConversation: true },
    });
    expect(screen.getAllByText(AI_CONVERSATION_NOTICE)).toHaveLength(1);
  });

  it("shows the sentence once before the transcript of a many-message conversation, outside the live region", async () => {
    getConversationMock.mockResolvedValueOnce(detailOf(summaryOne, 6));
    renderWithStore(<ActiveConversationPanel />, {
      assistantConversations: { items: [summaryOne], selectedConversationId: "conv-1" },
    });
    await waitFor(() => expect(screen.getByRole("log")).toBeInTheDocument());
    const notice = screen.getByText(AI_CONVERSATION_NOTICE);
    expect(screen.getAllByText(AI_CONVERSATION_NOTICE)).toHaveLength(1);
    const log = screen.getByRole("log");
    expect(log).not.toContainElement(notice);
    expect(notice.compareDocumentPosition(log) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
  });

  it("shows no sentence while the conversation is loading", () => {
    getConversationMock.mockReturnValue(new Promise(() => undefined));
    renderWithStore(<ActiveConversationPanel />, {
      assistantConversations: { items: [summaryOne], selectedConversationId: "conv-1" },
    });
    expect(screen.queryByText(AI_CONVERSATION_NOTICE)).toBeNull();
  });
});
