import { screen } from "@testing-library/react";

import { previewPatchSet } from "../../patchSets/services/patchSetService";
import { getConversation as getConversationRequest } from "../services/assistantConversationsService";
import { renderWithStore } from "../../../test/renderWithStore";
import type { AssistantConversationDetail, ClaudeToolMessageDto } from "../types";
import { summaryOne } from "../test/ActiveConversationPanelFixtures";
import { ActiveConversationPanel } from "./ActiveConversationPanel";

// HEL-2043 D8: a card after each proposing turn, only the newest actionable; the stored outcome renders after a
// reload; pipeline and combined keep the hand-off until HEL-2156.

jest.mock("../services/assistantConversationsService", () =>
  require("../test/ActiveConversationPanelMockFactories").assistantConversationsServiceMock(),
);
jest.mock("../../pipelines/services/outputService", () => ({
  ...jest.requireActual("../../pipelines/services/outputService"),
  listAllOutputs: jest.fn().mockResolvedValue([]),
}));

jest.mock("../../dashboards/services/dashboardService", () => ({
  ...jest.requireActual("../../dashboards/services/dashboardService"),
  fetchDashboards: jest.fn().mockResolvedValue([]),
}));
jest.mock("../../patchSets/services/patchSetService", () => ({
  ...jest.requireActual("../../patchSets/services/patchSetService"),
  previewPatchSet: jest.fn(),
}));

const getConversationMock = jest.mocked(getConversationRequest);

beforeAll(() => {
  HTMLDialogElement.prototype.showModal = jest.fn(function (this: HTMLDialogElement) {
    this.open = true;
  });
  HTMLDialogElement.prototype.close = jest.fn(function (this: HTMLDialogElement) {
    this.open = false;
  });
});

const proposeTurns = (
  id: string,
  name: string,
  tool: string,
  input: unknown,
): ClaudeToolMessageDto[] => [
  { role: "assistant", content: [{ blockType: "tool_use", id, name: tool, input }] },
  {
    role: "user",
    content: [{ blockType: "tool_result", toolUseId: id, content: "{}", isError: false }],
  },
  { role: "assistant", content: [{ blockType: "text", text: `Here is ${name}.` }] },
];

function renderConversation(detail: AssistantConversationDetail) {
  getConversationMock.mockResolvedValueOnce(detail);
  return renderWithStore(<ActiveConversationPanel />, {
    assistantConversations: { items: [summaryOne], selectedConversationId: "conv-1" },
  });
}

describe("ActiveConversationPanel proposals", () => {
  beforeEach(() => {
    getConversationMock.mockReset();
    jest.mocked(previewPatchSet).mockReset();
    jest.mocked(previewPatchSet).mockResolvedValue({
      edits: [
        {
          index: 0,
          kind: "panel",
          op: "update",
          before: { id: "p1", title: "Old" },
          after: { id: "p1", title: "New" },
          impact: [],
          fingerprint: "fp",
        },
      ],
    });
  });

  it("a dashboard proposal renders the card, not the hand-off", async () => {
    renderConversation({
      ...summaryOne,
      transcript: proposeTurns("t1", "board A", "propose_dashboard", {
        dashboardName: "Board A",
        panels: [{ title: "Notes", type: "text", content: "x" }],
      }),
    });
    expect(await screen.findByDisplayValue("Board A")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Apply" })).toBeInTheDocument();
    expect(screen.queryByText("Proposal ready")).not.toBeInTheDocument();
  });

  it("the card sits after the turn that holds its tool_use, before the next turn", async () => {
    const { container } = renderConversation({
      ...summaryOne,
      transcript: [
        ...proposeTurns("t1", "board A", "propose_dashboard", {
          dashboardName: "Board A",
          panels: [],
        }),
        { role: "user", content: [{ blockType: "text", text: "Thanks, anything else?" }] },
      ],
    });
    const card = await screen.findByRole("group", { name: /dashboard proposal/i });
    const later = screen.getByText("Thanks, anything else?");
    expect(card.compareDocumentPosition(later) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
    expect(container.querySelectorAll(".proposal-card")).toHaveLength(1);
  });

  it("two proposals: the older reads Replaced by a later proposal and only the newest has actions", async () => {
    renderConversation({
      ...summaryOne,
      transcript: [
        ...proposeTurns("t1", "board A", "propose_dashboard", {
          dashboardName: "Board A",
          panels: [],
        }),
        ...proposeTurns("t2", "board B", "propose_dashboard", {
          dashboardName: "Board B",
          panels: [{ title: "Notes", type: "text", content: "x" }],
        }),
      ],
    });
    expect(await screen.findByText("Replaced by a later proposal")).toBeInTheDocument();
    expect(screen.getAllByRole("button", { name: "Apply" })).toHaveLength(1);
    expect(screen.getByDisplayValue("Board B")).toBeInTheDocument();
  });

  it("a stored outcome on the conversation response renders Applied with its link after a refresh", async () => {
    renderConversation({
      ...summaryOne,
      transcript: proposeTurns("t1", "board A", "propose_dashboard", {
        dashboardName: "Board A",
        panels: [],
      }),
      proposalOutcomes: [
        {
          toolUseId: "t1",
          kind: "dashboard",
          status: "applied",
          retryable: false,
          links: [{ kind: "dashboard", id: "d1", name: "Board A" }],
          notes: [],
          updatedAt: "2026-01-01T00:00:00Z",
        },
      ],
    });
    expect(await screen.findByText("Applied")).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Board A" })).toHaveAttribute("href", "/dashboards/d1");
    expect(screen.queryByRole("button", { name: "Apply" })).not.toBeInTheDocument();
  });

  it("an undecided patch card previews once and does not preview again when the panel re-renders", async () => {
    getConversationMock.mockResolvedValueOnce({
      ...summaryOne,
      transcript: proposeTurns("t1", "a change", "propose_patch_set", {
        summary: "Rename",
        edits: [{ target: { kind: "panel", id: "p1" }, op: "update", patch: { title: "New" } }],
      }),
    });
    const { rerender } = renderWithStore(<ActiveConversationPanel />, {
      assistantConversations: { items: [summaryOne], selectedConversationId: "conv-1" },
    });
    expect(await screen.findByRole("button", { name: "Apply" })).toBeInTheDocument();
    expect(previewPatchSet).toHaveBeenCalledTimes(1);
    rerender(<ActiveConversationPanel />);
    rerender(<ActiveConversationPanel />);
    expect(screen.getByRole("button", { name: "Apply" })).toBeInTheDocument();
    expect(previewPatchSet).toHaveBeenCalledTimes(1);
  });

  it("a pipeline proposal keeps the hand-off", async () => {
    renderConversation({
      ...summaryOne,
      transcript: proposeTurns("t1", "a pipeline", "propose_pipeline", {
        pipelineName: "Feed",
        roots: [],
        steps: [],
        outputs: [],
      }),
    });
    expect(await screen.findByText("Proposal ready")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Apply" })).not.toBeInTheDocument();
  });
});
