import { act, fireEvent, screen } from "@testing-library/react";

import {
  dashboardExtracted,
  outcomeOf,
  renderCard,
  stubDialog,
  CONVERSATION_ID,
  DASHBOARD_TOOL_USE,
} from "../../test/proposalCardHarness";
import type { AssistantConversationDetail } from "../../types";

// HEL-2043 D6/D8: an applying outcome is polled every 3 s for up to 300 s; no response, a 503 or a 504 switches the card
// to applying and polls, and never re-sends; at the end of the window "Still applying" offers "Check again".

jest.mock("../../../pipelines/services/outputService", () => ({
  ...jest.requireActual("../../../pipelines/services/outputService"),
  listAllOutputs: jest.fn().mockResolvedValue([]),
}));
jest.mock("../../../dashboards/services/dashboardService", () => ({
  ...jest.requireActual("../../../dashboards/services/dashboardService"),
  fetchDashboards: jest.fn(),
}));
jest.mock("../../services/proposalOutcomeService", () => ({
  applyProposalOutcome: jest.fn(),
  rejectProposalOutcome: jest.fn(),
}));
jest.mock("../../services/assistantConversationsService", () => ({
  ...jest.requireActual("../../services/assistantConversationsService"),
  getConversation: jest.fn(),
}));

import { fetchDashboards } from "../../../dashboards/services/dashboardService";
import { listAllOutputs } from "../../../pipelines/services/outputService";
import { getConversation } from "../../services/assistantConversationsService";
import { applyProposalOutcome } from "../../services/proposalOutcomeService";

const get = jest.mocked(getConversation);
const apply = jest.mocked(applyProposalOutcome);

function detailWith(status: "applying" | "applied"): AssistantConversationDetail {
  return {
    id: CONVERSATION_ID,
    title: "t",
    pinned: false,
    updatedAt: "2026-01-01T00:00:00Z",
    transcript: [],
    proposalOutcomes: [
      outcomeOf(DASHBOARD_TOOL_USE, "dashboard", status, {
        links:
          status === "applied" ? [{ kind: "dashboard", id: "d1", name: "Sales overview" }] : [],
      }),
    ],
  };
}

beforeAll(stubDialog);
beforeEach(() => {
  jest.resetAllMocks();
  jest.mocked(listAllOutputs).mockResolvedValue([]);
  jest.mocked(fetchDashboards).mockResolvedValue([]);
  jest.useFakeTimers();
});
afterEach(() => jest.useRealTimers());

const tick = (ms: number) => act(async () => void (await jest.advanceTimersByTimeAsync(ms)));

describe("ProposalCard: the apply poll", () => {
  it("polls every 3 s while an outcome from a response is applying, then settles on the stored truth", async () => {
    get.mockResolvedValueOnce(detailWith("applying")).mockResolvedValue(detailWith("applied"));
    renderCard(dashboardExtracted, {
      outcomes: [outcomeOf(DASHBOARD_TOOL_USE, "dashboard", "applying")],
    });
    expect(screen.getByText("Applying…")).toBeInTheDocument();
    await tick(3_000);
    expect(get).toHaveBeenCalledTimes(1);
    await tick(3_000);
    expect(get).toHaveBeenCalledTimes(2);
    expect(await screen.findByText("Applied")).toBeInTheDocument();
    await tick(30_000);
    expect(get).toHaveBeenCalledTimes(2);
  });

  it.each([["no response, a 503 or a 504", { kind: "no-response" as const }]])(
    "%s: the card switches to applying and polls, and never re-sends",
    async (_name, decision) => {
      apply.mockResolvedValue(decision);
      get.mockResolvedValue(detailWith("applied"));
      renderCard(dashboardExtracted);
      await act(async () => {
        fireEvent.click(await screen.findByRole("button", { name: "Apply" }));
      });
      expect(screen.getByText("Applying…")).toBeInTheDocument();
      await tick(3_000);
      expect(await screen.findByText("Applied")).toBeInTheDocument();
      expect(apply).toHaveBeenCalledTimes(1);
    },
  );

  it("the window ends still applying: Still applying… with Check again, one GET that restarts the poll", async () => {
    get.mockResolvedValue(detailWith("applying"));
    renderCard(dashboardExtracted, {
      outcomes: [outcomeOf(DASHBOARD_TOOL_USE, "dashboard", "applying")],
    });
    await tick(305_000);
    expect(
      screen.getByText("Still applying. This can take a while for a pipeline."),
    ).toBeInTheDocument();
    const callsBefore = get.mock.calls.length;
    get.mockResolvedValue(detailWith("applied"));
    await act(async () => {
      fireEvent.click(screen.getByRole("button", { name: "Check again" }));
    });
    expect(get.mock.calls.length).toBe(callsBefore + 1);
    expect(await screen.findByText("Applied")).toBeInTheDocument();
  });

  it("leaving the conversation (unmount) stops the poll", async () => {
    get.mockResolvedValue(detailWith("applying"));
    const { unmount } = renderCard(dashboardExtracted, {
      outcomes: [outcomeOf(DASHBOARD_TOOL_USE, "dashboard", "applying")],
    });
    await tick(3_000);
    const calls = get.mock.calls.length;
    unmount();
    await tick(60_000);
    expect(get.mock.calls.length).toBe(calls);
  });
});
