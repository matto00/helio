import { waitFor } from "@testing-library/react";

import { store } from "../../../store/store";
import type { Dashboard } from "../../dashboards/types/dashboard";
import { dashboardUpserted } from "../../dashboards/state/dashboardsSlice";
import { fetchPanels } from "../../panels/state/panelThunks";
import type { ProposalOutcome } from "../proposalOutcomeTypes";
import type { AssistantConversationDetail } from "../types";
import { conversationCreated } from "./assistantConversationsSlice";
import { outcomeRecorded } from "./proposalOutcomesSlice";

// HEL-2043 (evaluation-3): the store learns of an applied outcome whether or not any card is mounted. These run against the
// REAL app store (its listeners included), with no card rendered at all: that is the "reader left" case by construction.

jest.mock("../../dashboards/services/dashboardService", () => ({
  ...jest.requireActual("../../dashboards/services/dashboardService"),
  fetchDashboards: jest.fn(),
}));
jest.mock("../../panels/services/panelService", () => ({
  ...jest.requireActual("../../panels/services/panelService"),
  fetchPanels: jest.fn(),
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
import { fetchPanels as fetchPanelsRequest } from "../../panels/services/panelService";
import { getPipelines } from "../../pipelines/services/pipelineService";
import { fetchSources } from "../../sources/services/dataSourceService";

const dashboard = (id: string) => ({ id, name: `Board ${id}` }) as Dashboard;
const link = (id: string) => ({ kind: "dashboard" as const, id, name: `Board ${id}` });

let n = 0;
function outcome(
  status: ProposalOutcome["status"],
  kind: ProposalOutcome["kind"],
  extra: Partial<ProposalOutcome> = {},
): ProposalOutcome {
  n += 1;
  return {
    toolUseId: `tu-${n}`,
    kind,
    status,
    retryable: false,
    links: [],
    notes: [],
    updatedAt: "2026-01-01T00:00:00Z",
    ...extra,
  };
}

const ids = () =>
  store
    .getState()
    .dashboards.items.map((d) => d.id)
    .sort();
const record = (conversationId: string, o: ProposalOutcome) =>
  store.dispatch(outcomeRecorded({ conversationId, outcome: o }));

function seedDetail(
  conversationId: string,
  outcomes: ProposalOutcome[],
): AssistantConversationDetail {
  return {
    id: conversationId,
    transcript: [],
    proposalOutcomes: outcomes,
  } as unknown as AssistantConversationDetail;
}

beforeEach(() => {
  jest.resetAllMocks();
  jest.mocked(fetchDashboards).mockResolvedValue([]);
  jest.mocked(fetchPanelsRequest).mockResolvedValue([]);
  jest.mocked(getPipelines).mockResolvedValue([]);
  jest.mocked(fetchSources).mockResolvedValue([]);
  for (const d of store.getState().dashboards.items) {
    store.dispatch({ type: "dashboards/dashboardRemoved", payload: d.id });
  }
});

describe("applied outcomes refresh the store with no card mounted", () => {
  it("removes a dashboard the patch set deleted and adds one it created", async () => {
    store.dispatch(dashboardUpserted(dashboard("doomed")));
    store.dispatch(dashboardUpserted(dashboard("keep")));
    jest.mocked(fetchDashboards).mockResolvedValue([dashboard("keep"), dashboard("made")]);
    record(
      "c-del",
      outcome("applied", "patch", { links: [link("made")], notes: ["Deleted dashboard Doomed"] }),
    );
    await waitFor(() => expect(ids()).toEqual(["keep", "made"]));
  });

  it("refetches the loaded dashboard's panels when the outcome links to it", async () => {
    store.dispatch(dashboardUpserted(dashboard("d-loaded")));
    jest.mocked(fetchDashboards).mockResolvedValue([dashboard("d-loaded")]);
    await store.dispatch(fetchPanels("d-loaded"));
    jest.mocked(fetchPanelsRequest).mockClear();
    record("c-panels", outcome("applied", "patch", { links: [link("d-loaded")] }));
    await waitFor(() => expect(fetchPanelsRequest).toHaveBeenCalledWith("d-loaded"));
  });

  it("refetches pipelines and sources for a patch set, and neither for a dashboard proposal", async () => {
    record(
      "c-lists",
      outcome("applied", "patch", { notes: ["Deleted pipeline P", "Deleted data source S"] }),
    );
    await waitFor(() => expect(getPipelines).toHaveBeenCalledTimes(1));
    expect(fetchSources).toHaveBeenCalledTimes(1);
    jest.mocked(getPipelines).mockClear();
    jest.mocked(fetchSources).mockClear();
    record("c-lists", outcome("applied", "dashboard", { links: [link("x")] }));
    await waitFor(() => expect(fetchDashboards).toHaveBeenCalled());
    expect(getPipelines).not.toHaveBeenCalled();
    expect(fetchSources).not.toHaveBeenCalled();
  });

  it("refreshes once per apply", async () => {
    record("c-once", outcome("applied", "patch", { links: [link("a")] }));
    await waitFor(() => expect(fetchDashboards).toHaveBeenCalled());
    await new Promise((resolve) => setTimeout(resolve, 20));
    expect(fetchDashboards).toHaveBeenCalledTimes(1);
  });

  it("an outcome that settles from applying to applied through a conversation response is fresh", async () => {
    const applying = outcome("applying", "patch");
    record("c-seed", applying);
    store.dispatch(dashboardUpserted(dashboard("gone")));
    jest.mocked(fetchDashboards).mockResolvedValue([]);
    store.dispatch(
      conversationCreated(
        seedDetail("c-seed", [
          { ...applying, status: "applied", links: [], notes: ["Deleted dashboard Gone"] },
        ]),
      ),
    );
    await waitFor(() => expect(ids()).toEqual([]));
  });

  it("an outcome already applied when first loaded only makes sure its dashboard exists", async () => {
    jest.mocked(fetchDashboards).mockResolvedValue([dashboard("late")]);
    store.dispatch(dashboardUpserted(dashboard("stays")));
    store.dispatch(
      conversationCreated(
        seedDetail("c-load", [outcome("applied", "patch", { links: [link("late")] })]),
      ),
    );
    await waitFor(() => expect(ids()).toEqual(["late", "stays"]));
    expect(fetchPanelsRequest).not.toHaveBeenCalled();
    expect(getPipelines).not.toHaveBeenCalled();
  });
});

describe("a conversation that was already loaded", () => {
  it("treats an outcome that appears applied as fresh (another tab applied it)", async () => {
    store.dispatch(dashboardUpserted(dashboard("d-away")));
    store.dispatch(dashboardUpserted(dashboard("d-doomed")));
    jest.mocked(fetchDashboards).mockResolvedValue([dashboard("d-away")]);
    await store.dispatch(fetchPanels("d-away"));
    jest.mocked(fetchPanelsRequest).mockClear();
    // A conversation with nothing decided comes back with no `proposalOutcomes` at all (the real server omits the field).
    store.dispatch(
      conversationCreated({
        id: "c-tab",
        transcript: [],
      } as unknown as AssistantConversationDetail),
    );
    store.dispatch(
      conversationCreated(
        seedDetail("c-tab", [outcome("applied", "patch", { links: [link("d-away")] })]),
      ),
    );
    await waitFor(() => expect(fetchPanelsRequest).toHaveBeenCalledWith("d-away"));
    await waitFor(() => expect(ids()).toEqual(["d-away"]));
  });
});

describe("the reconcile after a patch set", () => {
  it("never removes a dashboard that appeared while the list request was in flight", async () => {
    store.dispatch(dashboardUpserted(dashboard("old")));
    let release: (list: Dashboard[]) => void = () => undefined;
    jest.mocked(fetchDashboards).mockReturnValue(new Promise((resolve) => (release = resolve)));
    record("c-race", outcome("applied", "patch", { links: [link("old")] }));
    await waitFor(() => expect(fetchDashboards).toHaveBeenCalled());
    store.dispatch(dashboardUpserted(dashboard("born-meanwhile")));
    release([dashboard("old")]);
    await waitFor(() => expect(fetchDashboards).toHaveBeenCalledTimes(1));
    await new Promise((resolve) => setTimeout(resolve, 20));
    expect(ids()).toEqual(["born-meanwhile", "old"]);
  });
});

describe("a conversation met for the first time", () => {
  it("treats an outcome applied after this tab started as fresh (another tab applied it meanwhile)", async () => {
    store.dispatch(dashboardUpserted(dashboard("d-first")));
    jest.mocked(fetchDashboards).mockResolvedValue([dashboard("d-first")]);
    await store.dispatch(fetchPanels("d-first"));
    jest.mocked(fetchPanelsRequest).mockClear();
    const justNow = new Date(Date.now() + 60_000).toISOString();
    store.dispatch(
      conversationCreated(
        seedDetail("c-first", [
          outcome("applied", "patch", { links: [link("d-first")], updatedAt: justNow }),
        ]),
      ),
    );
    await waitFor(() => expect(fetchPanelsRequest).toHaveBeenCalledWith("d-first"));
  });
});
