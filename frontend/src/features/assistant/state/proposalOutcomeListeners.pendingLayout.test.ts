import { waitFor } from "@testing-library/react";

import { store } from "../../../store/store";
import {
  dashboardRemoved,
  dashboardUpserted,
  setLayoutPending,
  setSelectedDashboardId,
} from "../../dashboards/state/dashboardsSlice";
import type { Dashboard } from "../../dashboards/types/dashboard";
import type { ProposalOutcome } from "../proposalOutcomeTypes";
import { invalidateAffectedState } from "../../patchSets/state/patchSetsSlice";
import type { PatchSet } from "../../patchSets/types/patchSet";
import { outcomeRecorded } from "./proposalOutcomesSlice";

// HEL-2043 (evaluation-5, change request 2): the assistant opens on top of a live dashboard, so an apply can land while the
// open page holds a layout change that is not saved yet. The refresh takes the new name and appearance but keeps that layout
// AND the layout version it was derived from, so the later save is either accepted or meets the existing 409 conflict path.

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

const item = (panelId: string, x: number) => ({ panelId, x, y: 0, w: 4, h: 4 });
const layoutOf = (...items: ReturnType<typeof item>[]) => ({
  lg: items,
  md: items,
  sm: items,
  xs: items,
});

const base = (over: Partial<Dashboard> = {}) =>
  ({
    id: "d-pending",
    name: "Old name",
    layout: layoutOf(item("p1", 0)),
    layoutVersion: 3,
    ...over,
  }) as unknown as Dashboard;

let n = 0;
const applied = (id: string): ProposalOutcome => {
  n += 1;
  return {
    toolUseId: `tu-pending-${n}`,
    kind: "patch",
    status: "applied",
    retryable: false,
    links: [{ kind: "dashboard", id, name: "Renamed" }],
    notes: [],
    updatedAt: "2026-01-01T00:00:00Z",
  };
};

const stored = () => store.getState().dashboards.items.find((d) => d.id === "d-pending");

beforeEach(() => {
  jest.resetAllMocks();
  jest.mocked(fetchPanelsRequest).mockResolvedValue([]);
  jest.mocked(getPipelines).mockResolvedValue([]);
  jest.mocked(fetchSources).mockResolvedValue([]);
  store.dispatch(dashboardRemoved("d-pending"));
  store.dispatch(setLayoutPending(false));
});

describe("an applied outcome over a dashboard with an unsaved layout change", () => {
  it("takes the new name and keeps the pending layout and its version", async () => {
    const dragged = layoutOf(item("p1", 6));
    store.dispatch(dashboardUpserted(base({ layout: dragged })));
    store.dispatch(setSelectedDashboardId("d-pending"));
    store.dispatch(setLayoutPending(true));
    // The server moved on: a renamed dashboard, a panel added (so a newer layout version).
    jest
      .mocked(fetchDashboards)
      .mockResolvedValue([
        base({ name: "Renamed", layout: layoutOf(item("p1", 0), item("p2", 4)), layoutVersion: 4 }),
      ]);
    store.dispatch(outcomeRecorded({ conversationId: "c-pending", outcome: applied("d-pending") }));
    await waitFor(() => expect(stored()?.name).toBe("Renamed"));
    expect(stored()?.layout).toBe(dragged);
    expect(stored()?.layoutVersion).toBe(3);
    expect(store.getState().dashboards.hasPendingLayout).toBe(true);
  });

  it("adopts the server layout and version when nothing is pending", async () => {
    store.dispatch(dashboardUpserted(base()));
    store.dispatch(setSelectedDashboardId("d-pending"));
    const server = layoutOf(item("p1", 0), item("p2", 4));
    jest
      .mocked(fetchDashboards)
      .mockResolvedValue([base({ name: "Renamed", layout: server, layoutVersion: 4 })]);
    store.dispatch(outcomeRecorded({ conversationId: "c-quiet", outcome: applied("d-pending") }));
    await waitFor(() => expect(stored()?.layoutVersion).toBe(4));
    expect(stored()?.layout).toEqual(server);
  });

  it("does not hold a layout back for a dashboard other than the one with the pending change", async () => {
    store.dispatch(dashboardUpserted(base()));
    store.dispatch(dashboardUpserted(base({ id: "d-other", name: "Other" })));
    store.dispatch(setSelectedDashboardId("d-other"));
    store.dispatch(setLayoutPending(true));
    const server = layoutOf(item("p1", 0), item("p2", 4));
    jest
      .mocked(fetchDashboards)
      .mockResolvedValue([base({ name: "Renamed", layout: server, layoutVersion: 4 })]);
    store.dispatch(outcomeRecorded({ conversationId: "c-other", outcome: applied("d-pending") }));
    await waitFor(() => expect(stored()?.layoutVersion).toBe(4));
    store.dispatch(dashboardRemoved("d-other"));
  });

  it("an Undo of a dashboard edit keeps the pending layout too", () => {
    const dragged = layoutOf(item("p1", 6));
    store.dispatch(dashboardUpserted(base({ layout: dragged })));
    store.dispatch(setSelectedDashboardId("d-pending"));
    store.dispatch(setLayoutPending(true));
    const patchSet = { edits: [{ target: { kind: "dashboard", id: "d-pending" }, op: "update" }] };
    invalidateAffectedState(
      patchSet as unknown as PatchSet,
      [
        {
          index: 0,
          resultingState: base({
            name: "Back",
            meta: {} as never,
            appearance: {} as never,
            layout: layoutOf(item("p1", 0)),
            layoutVersion: 5,
          }) as unknown as Record<string, unknown>,
        },
      ],
      store.dispatch,
      store.getState,
    );
    expect(stored()?.name).toBe("Back");
    expect(stored()?.layout).toBe(dragged);
    expect(stored()?.layoutVersion).toBe(3);
  });
});
