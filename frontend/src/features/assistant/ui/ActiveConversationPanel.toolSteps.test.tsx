// HEL-2041 -- panel-level wiring: sentences instead of raw tool calls, web_search steps rendered, a reply's known id named,
// and the same transcript rendering identically whether it arrived by GET or by the HEL-2038 recovery poll.
import { screen, waitFor } from "@testing-library/react";

import { getConversation as getConversationRequest } from "../services/assistantConversationsService";
import { renderWithStore } from "../../../test/renderWithStore";
import { summaryOne } from "../test/ActiveConversationPanelFixtures";
import type { AssistantConversationDetail, ClaudeToolMessageDto } from "../types";
import { ActiveConversationPanel } from "./ActiveConversationPanel";

jest.mock("../services/assistantConversationsService", () =>
  require("../test/ActiveConversationPanelMockFactories").assistantConversationsServiceMock(),
);

const getConversationMock = jest.mocked(getConversationRequest);
const DASH_ID = "3f2b8c1e-9d4a-4e7b-8a21-5c6d7e8f9a0b";

const transcript: ClaudeToolMessageDto[] = [
  {
    role: "assistant",
    content: [
      { blockType: "tool_use", id: "tu-1", name: "find", input: { query: "sales" } },
      {
        blockType: "server_tool_use",
        id: "ws-1",
        name: "web_search",
        input: { query: "oslo weather" },
      },
    ],
  },
  {
    role: "user",
    content: [
      {
        blockType: "tool_result",
        toolUseId: "tu-1",
        content: JSON.stringify([
          { id: DASH_ID, resourceType: "dashboard", name: "Sales overview", description: "" },
        ]),
        isError: false,
      },
      {
        blockType: "web_search_tool_result",
        toolUseId: "ws-1",
        name: "web_search",
        result: [{ url: "https://example.com" }],
      },
    ],
  },
  { role: "assistant", content: [{ blockType: "text", text: `I opened ${DASH_ID} for you.` }] },
];

const detail: AssistantConversationDetail = { ...summaryOne, transcript };

function transcriptHtml(): string {
  // React's generated ids (`useId`) differ between renders; the markup must not otherwise.
  return document
    .querySelector(".active-conversation-panel__transcript")!
    .innerHTML.replace(/_r_[0-9a-z]+_/g, "_r_");
}

describe("ActiveConversationPanel tool steps", () => {
  beforeEach(() => {
    getConversationMock.mockReset();
  });

  it("renders sentences and a web_search step, and names a known id in the reply", async () => {
    getConversationMock.mockResolvedValueOnce(detail);
    renderWithStore(<ActiveConversationPanel />, {
      assistantConversations: { items: [summaryOne], selectedConversationId: "conv-1" },
    });

    expect(await screen.findByText('Searched for "sales" and found 1 match')).toBeInTheDocument();
    expect(screen.getByText('Searched the web for "oslo weather"')).toBeInTheDocument();
    // The markdown view is lazy (unresolved in jest), so the plain Suspense fallback carries the reply.
    expect(screen.getByText("I opened Sales overview for you.")).toBeInTheDocument();
    expect(document.body.textContent).not.toContain(DASH_ID);
  });

  it("renders a recovery-poll transcript identically to a fetched one", async () => {
    getConversationMock.mockResolvedValueOnce(detail);
    const first = renderWithStore(<ActiveConversationPanel />, {
      assistantConversations: { items: [summaryOne], selectedConversationId: "conv-1" },
    });
    await screen.findByText('Searched the web for "oslo weather"');
    const fetched = transcriptHtml();
    first.unmount();

    // The recovery poll fulfils the same thunk, leaving the same transcript in the slice; the panel's own select
    // re-reads the same detail either way.
    getConversationMock.mockResolvedValueOnce(detail);
    renderWithStore(<ActiveConversationPanel />, {
      assistantConversations: {
        items: [summaryOne],
        selectedConversationId: "conv-1",
        activeConversation: { data: detail, status: "succeeded", error: null },
      },
    });
    await waitFor(() =>
      expect(screen.getByText('Searched the web for "oslo weather"')).toBeInTheDocument(),
    );
    expect(transcriptHtml()).toBe(fetched);
  });
});
