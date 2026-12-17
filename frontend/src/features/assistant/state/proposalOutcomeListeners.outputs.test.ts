import { waitFor } from "@testing-library/react";

import { store } from "../../../store/store";
import type { Dashboard } from "../../dashboards/types/dashboard";
import { subscribeOutputRefresh } from "../../panels/state/outputFreshness";
import type { ProposalOutcome } from "../proposalOutcomeTypes";
import type { AssistantConversationDetail } from "../types";
import { conversationCreated } from "./assistantConversationsSlice";
import { outcomeRecorded } from "./proposalOutcomesSlice";

// HEL-2043 (skeptic-final-2 CR1): EVERY way an outcome becomes applied in this tab -- this tab's 200, a 409 from another tab or the
// poll (all three arrive as `outcomeRecorded`), and a conversation response -- tells the mounted panels to re-read their Output.
// Real app store and listeners, no card mounted.

jest.mock("../../dashboards/services/dashboardService", () => ({
  ...jest.requireActual("../../dashboards/services/dashboardService"),
  fetchDashboards: jest.fn(),
}));
jest.mock("../../pipelines/services/pipelineService", () => ({
  ...jest.requireActual("../../pipelines/services/pipelineService"),
  getPipelines: jest.fn(),
}));
jest.mock("../../sources/services/dataSourceService", () => ({
  ...jest.requireActual("../../sources/services/dataSourceService"),
  fetchSources: jest.fn(),
}));

import { fetchDashboards } from "../../dashboards/services/dashboardService";
import { getPipelines } from "../../pipelines/services/pipelineService";
import { fetchSources } from "../../sources/services/dataSourceService";

let n = 0;
function outcome(
  status: ProposalOutcome["status"],
  kind: ProposalOutcome["kind"],
  extra: Partial<ProposalOutcome> = {},
): ProposalOutcome {
  n += 1;
  return {
    toolUseId: `tu-out-${n}`,
    kind,
    status,
    retryable: false,
    links: [],
    notes: [],
    updatedAt: "2026-01-01T00:00:00Z",
    ...extra,
  };
}

const detail = (id: string, outcomes: ProposalOutcome[]) =>
  ({ id, transcript: [], proposalOutcomes: outcomes }) as unknown as AssistantConversationDetail;

let refreshes = 0;
let unsubscribe: () => void = () => undefined;
beforeEach(() => {
  jest.resetAllMocks();
  jest.mocked(fetchDashboards).mockResolvedValue([] as Dashboard[]);
  jest.mocked(getPipelines).mockResolvedValue([]);
  jest.mocked(fetchSources).mockResolvedValue([]);
  refreshes = 0;
  unsubscribe = subscribeOutputRefresh(() => {
    refreshes += 1;
  });
});
afterEach(() => unsubscribe());

describe("an applied patch set re-reads the mounted panels' Outputs", () => {
  it("when this tab's own apply (or a 409 from another tab, or the poll) records it", async () => {
    store.dispatch(
      outcomeRecorded({ conversationId: "c-out-1", outcome: outcome("applied", "patch") }),
    );
    await waitFor(() => expect(refreshes).toBe(1));
  });

  it("when a conversation response settles it from applying to applied", async () => {
    const applying = outcome("applying", "patch");
    store.dispatch(outcomeRecorded({ conversationId: "c-out-2", outcome: applying }));
    expect(refreshes).toBe(0);
    store.dispatch(conversationCreated(detail("c-out-2", [{ ...applying, status: "applied" }])));
    await waitFor(() => expect(refreshes).toBe(1));
  });

  it("when a conversation already loaded now shows it applied (another tab applied it)", async () => {
    store.dispatch(
      conversationCreated({
        id: "c-out-3",
        transcript: [],
      } as unknown as AssistantConversationDetail),
    );
    store.dispatch(conversationCreated(detail("c-out-3", [outcome("applied", "patch")])));
    await waitFor(() => expect(refreshes).toBe(1));
  });

  it("once per apply", async () => {
    store.dispatch(
      outcomeRecorded({ conversationId: "c-out-4", outcome: outcome("applied", "patch") }),
    );
    await waitFor(() => expect(refreshes).toBe(1));
    await new Promise((resolve) => setTimeout(resolve, 20));
    expect(refreshes).toBe(1);
  });
});

describe("nothing re-reads an Output when none could have changed", () => {
  it("not for a dashboard proposal, a failed apply, or an outcome already applied when first loaded", async () => {
    store.dispatch(
      outcomeRecorded({ conversationId: "c-out-5", outcome: outcome("applied", "dashboard") }),
    );
    store.dispatch(
      outcomeRecorded({ conversationId: "c-out-5", outcome: outcome("failed", "patch") }),
    );
    store.dispatch(conversationCreated(detail("c-out-6", [outcome("applied", "patch")])));
    await new Promise((resolve) => setTimeout(resolve, 30));
    expect(refreshes).toBe(0);
  });
});
