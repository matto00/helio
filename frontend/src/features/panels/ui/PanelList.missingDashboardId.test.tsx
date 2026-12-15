import { act, screen, waitFor } from "@testing-library/react";

import { renderWithStore } from "../../../test/renderWithStore";
import { createDashboard } from "../../dashboards/state/dashboardsSlice";
import { PanelList } from "./PanelList";
import {
  defaultDashboardAppearance,
  defaultDashboardLayout,
  defaultMeta,
} from "../test/PanelListHelpers";

// HEL-2135 D3: after a create/duplicate/import response that carries no dashboard id, the panel area shows the handled
// "No dashboard open" state, never a loading skeleton that cannot end and never a blank area. Two starts: `idle` with no
// panels (the skeleton case) and `succeeded` with ANOTHER dashboard's panels (the blank case). An owner fixture is
// required: a user who owns nothing gets the first-run drop zone instead.

jest.mock("../services/panelService", () => ({
  createPanel: jest.fn(),
  fetchPanels: jest.fn(() => new Promise(() => undefined)),
  updatePanelAppearance: jest.fn(),
}));
jest.mock("./grid/PanelGrid", () => ({ PanelGrid: () => null }));
jest.mock("../../dashboards/services/dashboardService", () => ({ createDashboard: jest.fn() }));
jest.mock("../../pipelines/services/pipelineService", () => ({
  ...jest.requireActual("../../pipelines/services/pipelineService"),
  getPipelines: jest.fn(() => Promise.reject(new Error("unmocked"))),
}));
jest.mock("../../sources/services/dataSourceService", () => ({
  ...jest.requireActual("../../sources/services/dataSourceService"),
  fetchSources: jest.fn(() => Promise.reject(new Error("unmocked"))),
}));
jest.mock("../../auth/services/authService", () => ({
  updateUserPreferencesRequest: jest.fn().mockResolvedValue({ accentColor: null, zoomLevels: {} }),
}));

const ownerDashboard = {
  id: "dashboard-1",
  name: "Mine",
  accessRole: "owner" as const,
  ownerId: "me",
  meta: defaultMeta,
  appearance: defaultDashboardAppearance,
  layout: defaultDashboardLayout,
};
const idLess = {
  name: "no id",
  meta: defaultMeta,
  appearance: defaultDashboardAppearance,
  layout: defaultDashboardLayout,
} as never;

describe("PanelList after a response with no dashboard id", () => {
  it.each([
    ["idle with no panels", { items: [], status: "idle" as const }],
    [
      "succeeded with another dashboard's panels",
      {
        items: [{ id: "p-other", dashboardId: "dashboard-2", title: "Elsewhere" }],
        loadedDashboardId: "dashboard-2",
        status: "succeeded" as const,
      },
    ],
  ])("shows 'No dashboard open' (%s)", async (_name, panels) => {
    const { store } = renderWithStore(<PanelList />, {
      auth: { status: "authenticated", currentUser: { id: "me" } as never },
      dashboards: {
        items: [ownerDashboard],
        selectedDashboardId: "dashboard-1",
        status: "succeeded",
      },
      panels,
    });
    act(() => {
      store.dispatch(createDashboard.fulfilled(idLess, "r", { name: "no id" }));
    });
    expect(store.getState().dashboards.selectedDashboardId).toBeNull();
    expect(screen.getByText("No dashboard open")).toBeInTheDocument();
    // The skeleton the first frame showed fades out and unmounts on the next frame; it must go, not stay.
    await waitFor(() => expect(document.querySelector('[aria-label="Loading panels"]')).toBeNull());
  });
});
