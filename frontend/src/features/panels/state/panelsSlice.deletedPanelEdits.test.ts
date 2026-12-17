import { configureStore } from "@reduxjs/toolkit";

import * as panelService from "../services/panelService";
import { dashboardsReducer } from "../../dashboards/state/dashboardsSlice";
import {
  accumulatePanelUpdate,
  deletePanel,
  fetchPanels,
  markDashboardPanelsStale,
  panelsReducer,
  panelsRestored,
} from "./panelsSlice";
import { makeTextPanel } from "../../../test/panelFixtures";

// HEL-2171: a staged title/appearance edit of a panel that no longer exists was never dropped, so every later batch save
// carried its id, the server answered 404 for the WHOLE batch, and no other panel's edit could be saved. The pending entry is
// now dropped when the panel's own delete succeeds (D1) and when a complete same-dashboard panel-list read no longer
// returns a panel that was loaded (D2, the path both change-set delete flows take: mark stale, then refetch).

const panelA = makeTextPanel({ id: "A", dashboardId: "d1", title: "Alpha" });
const panelB = makeTextPanel({ id: "B", dashboardId: "d1", title: "Beta" });

function makeStore(items = [panelA, panelB]) {
  const store = configureStore({
    reducer: { panels: panelsReducer, dashboards: dashboardsReducer },
  });
  store.dispatch(panelsRestored({ dashboardId: "d1", items }));
  for (const panel of items) {
    store.dispatch(
      accumulatePanelUpdate({ panelId: panel.id, fields: { title: `New ${panel.title}` } }),
    );
  }
  return store;
}

const dispatchThunk = (store: ReturnType<typeof makeStore>, thunk: unknown) =>
  // @ts-expect-error -- the test store has fewer slices than the full RootState
  store.dispatch(thunk);

describe("D1: the panel's own delete", () => {
  afterEach(() => jest.restoreAllMocks());

  it("drops the deleted panel's staged edit and keeps every other one", async () => {
    jest.spyOn(panelService, "deletePanel").mockResolvedValue(undefined);
    const store = makeStore();
    await dispatchThunk(store, deletePanel({ panelId: "A", dashboardId: "d1" }));
    expect(Object.keys(store.getState().panels.pendingPanelUpdates)).toEqual(["B"]);
  });

  it("keeps the staged edit when the delete fails (the panel is still there)", async () => {
    jest.spyOn(panelService, "deletePanel").mockRejectedValue(new Error("500"));
    const store = makeStore();
    await dispatchThunk(store, deletePanel({ panelId: "A", dashboardId: "d1" }));
    expect(Object.keys(store.getState().panels.pendingPanelUpdates).sort()).toEqual(["A", "B"]);
    expect(store.getState().panels.items.map((p) => p.id)).toEqual(["A", "B"]);
  });
});

describe("D2: a complete panel-list read of the loaded dashboard", () => {
  afterEach(() => jest.restoreAllMocks());

  // The real sequence of both change-set paths (`refreshLoadedDashboardPanels`): mark the loaded dashboard stale, refetch.
  async function staleThenRead(store: ReturnType<typeof makeStore>, fresh: unknown[]) {
    jest.spyOn(panelService, "fetchPanels").mockResolvedValue(fresh as never);
    store.dispatch(markDashboardPanelsStale("d1"));
    await dispatchThunk(store, fetchPanels("d1"));
  }

  it("drops the staged edit of a panel the read no longer returns, keeps the rest", async () => {
    const store = makeStore();
    await staleThenRead(store, [panelB]);
    expect(Object.keys(store.getState().panels.pendingPanelUpdates)).toEqual(["B"]);
    expect(store.getState().panels.items.map((p) => p.id)).toEqual(["B"]);
  });

  it("keeps everything when every pending panel is still returned", async () => {
    const store = makeStore();
    await staleThenRead(store, [panelA, panelB]);
    expect(Object.keys(store.getState().panels.pendingPanelUpdates).sort()).toEqual(["A", "B"]);
  });

  it("never drops an edit staged on a panel the loaded list did not contain", async () => {
    const store = makeStore();
    store.dispatch(accumulatePanelUpdate({ panelId: "other-dashboard", fields: { title: "X" } }));
    await staleThenRead(store, [panelB]);
    expect(Object.keys(store.getState().panels.pendingPanelUpdates).sort()).toEqual([
      "B",
      "other-dashboard",
    ]);
  });

  it("drops nothing when the loaded items belong to another dashboard", async () => {
    const store = makeStore();
    jest.spyOn(panelService, "fetchPanels").mockResolvedValue([] as never);
    await dispatchThunk(store, fetchPanels("d2"));
    expect(Object.keys(store.getState().panels.pendingPanelUpdates).sort()).toEqual(["A", "B"]);
  });

  it("drops nothing on a read of exactly the page limit (it may be a partial list)", async () => {
    const store = makeStore();
    // 200 panels that do not include A: a full page, so A's absence proves nothing.
    const fullPage = [panelB];
    for (let i = 0; i < 199; i += 1) {
      fullPage.push(makeTextPanel({ id: `fill-${i}`, dashboardId: "d1" }));
    }
    await staleThenRead(store, fullPage);
    expect(Object.keys(store.getState().panels.pendingPanelUpdates).sort()).toEqual(["A", "B"]);
  });

  it("drops nothing on a warm restore of a cached list", () => {
    const store = makeStore();
    store.dispatch(panelsRestored({ dashboardId: "d1", items: [panelB] }));
    expect(Object.keys(store.getState().panels.pendingPanelUpdates).sort()).toEqual(["A", "B"]);
  });
});
