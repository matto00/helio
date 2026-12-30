// HEL-2276 D10: which dashboard's opening joins its cards' first reads. The seam is `fetchPanels`, before any card mounts.
import { configureStore } from "@reduxjs/toolkit";

import { authReducer } from "../../auth/state/authSlice";
import { dashboardsReducer } from "../../dashboards/state/dashboardsSlice";
import { fetchPanels as fetchPanelsRequest } from "../services/panelService";
import { makeOutputPanel } from "../../../test/panelFixtures";
import { setDashboardOpening } from "../../../services/openingReads";
import { panelsReducer } from "./panelsSlice";
import { fetchPanels } from "./panelThunks";

jest.mock("../services/panelService", () => ({
  ...jest.requireActual("../services/panelService"),
  fetchPanels: jest.fn(),
}));
jest.mock("../../../services/openingReads", () => ({
  ...jest.requireActual("../../../services/openingReads"),
  setDashboardOpening: jest.fn(),
}));

const panelsRequest = jest.mocked(fetchPanelsRequest);
const opening = jest.mocked(setDashboardOpening);

const panels = [makeOutputPanel({ id: "p", dashboardId: "d", config: { outputId: "out" } })];

async function open(dashboard: { ownerId?: string }) {
  const store = configureStore({
    reducer: { panels: panelsReducer, dashboards: dashboardsReducer, auth: authReducer },
  });
  store.dispatch({
    type: "auth/login/fulfilled",
    payload: { user: { id: "me" }, expiresAt: "2030-01-01T00:00:00Z" },
  });
  store.dispatch({
    type: "dashboards/fetchDashboards/fulfilled",
    payload: [{ id: "d", name: "d", ...dashboard }],
  });
  await (store.dispatch as (a: unknown) => Promise<unknown>)(fetchPanels("d"));
}

beforeEach(() => {
  jest.resetAllMocks();
  panelsRequest.mockResolvedValue(panels);
});

it("joins on the user's own dashboard", async () => {
  await open({ ownerId: "me" });
  expect(opening.mock.calls).toEqual([[true]]);
});

it("joins nothing on someone else's dashboard", async () => {
  await open({ ownerId: "someone" });
  expect(opening.mock.calls).toEqual([[false]]);
});

it("joins nothing on a dashboard the user can't open", async () => {
  panelsRequest.mockRejectedValue(new Error("403"));
  await open({ ownerId: "me" });
  expect(opening).not.toHaveBeenCalled();
});
