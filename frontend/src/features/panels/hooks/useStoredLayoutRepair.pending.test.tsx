// HEL-2043 (evaluation-5): the assistant can add a panel while the open page holds a layout change that is not saved. The
// displayed layout is then the reader's edit, not the stored one, and a repair computed from it would be answered with the
// server layout and replace the edit. The repair waits for the save (or the discard) and then looks at the stored layout.
import { configureStore } from "@reduxjs/toolkit";
import { act, render } from "@testing-library/react";
import { Provider } from "react-redux";

import { repairDashboardLayout } from "../../dashboards/services/dashboardService";
import { dashboardsReducer, setLayoutPending } from "../../dashboards/state/dashboardsSlice";
import type { DashboardLayout } from "../../dashboards/types/dashboard";
import { authReducer } from "../../auth/state/authSlice";
import { makeOutputPanel } from "../../../test/panelFixtures";
import { panelsReducer } from "../state/panelsSlice";
import { useStoredLayoutRepair } from "./useStoredLayoutRepair";

jest.mock("../../dashboards/services/dashboardService", () => ({
  fetchDashboards: jest.fn(),
  updateDashboardLayout: jest.fn(),
  repairDashboardLayout: jest.fn(),
}));

const panels = ["a", "b"].map((id) => makeOutputPanel({ id, dashboardId: "d1", title: id }));
const item = (panelId: string, x: number) => ({ panelId, x, y: 0, w: 3, h: 3 });
// Panel "b" has no item in any breakpoint: a layout a repair would complete.
const orphan = {
  lg: [item("a", 0)],
  md: [item("a", 0)],
  sm: [item("a", 0)],
  xs: [item("a", 0)],
} as DashboardLayout;

function Probe() {
  useStoredLayoutRepair({ dashboardId: "d1", layout: orphan, panels });
  return null;
}

// Built here (not with renderWithStore) so the pending flag is set before the first effect runs.
function mount(pending: boolean) {
  const dashboards = dashboardsReducer(undefined, { type: "init" });
  const store = configureStore({
    reducer: { auth: authReducer, dashboards: dashboardsReducer, panels: panelsReducer },
    preloadedState: {
      auth: {
        ...authReducer(undefined, { type: "init" }),
        status: "authenticated" as const,
        currentUser: {
          id: "owner",
          email: "o@example.com",
          displayName: null,
          avatarUrl: null,
          createdAt: "",
          tier: "free" as const,
        },
      },
      dashboards: {
        ...dashboards,
        items: [{ id: "d1", name: "D", layout: orphan, ownerId: "owner" }],
        hasPendingLayout: pending,
      } as never,
      panels: {
        ...panelsReducer(undefined, { type: "init" }),
        items: panels,
        status: "succeeded" as const,
        loadedDashboardId: "d1",
      },
    },
  });
  render(
    <Provider store={store}>
      <Probe />
    </Provider>,
  );
  return store;
}

beforeEach(() => {
  jest.mocked(repairDashboardLayout).mockReset();
  jest.mocked(repairDashboardLayout).mockResolvedValue({ id: "d1", layout: orphan } as never);
});

describe("the owner's stored-layout repair and an unsaved layout change", () => {
  it("waits while a layout change is pending, then repairs once it is saved", async () => {
    const store = mount(true);
    await act(async () => {});
    expect(repairDashboardLayout).not.toHaveBeenCalled();
    act(() => {
      store.dispatch(setLayoutPending(false));
    });
    await act(async () => {});
    expect(repairDashboardLayout).toHaveBeenCalledTimes(1);
  });

  it("repairs at once when nothing is pending", async () => {
    mount(false);
    await act(async () => {});
    expect(repairDashboardLayout).toHaveBeenCalledTimes(1);
  });
});
