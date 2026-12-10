import { configureStore } from "@reduxjs/toolkit";

import * as panelService from "../services/panelService";
import * as dashboardService from "../../dashboards/services/dashboardService";
import { panelsReducer } from "./panelsSlice";
import { deletePanel } from "./panelThunks";
import { setLayoutFlush } from "./layoutFlushRegistry";
import { dashboardsReducer } from "../../dashboards/state/dashboardsSlice";
import { makeTextPanel } from "../../../test/panelFixtures";

// HEL-2028 evaluation-1 CR 5a: deleting a group returns its members to the grid server-side and the thunk then replaces
// the store layout from the server. A staged drag must therefore be written first, and a failed write must stop the delete.
const initialPanels = () => panelsReducer(undefined, { type: "init" });

function makeStore() {
  const group = {
    ...makeTextPanel({ id: "g", dashboardId: "d1" }),
    type: "group",
    config: { members: [{ panelId: "a" }, { panelId: "b" }], arrangement: "auto" },
  };
  return configureStore({
    reducer: { panels: panelsReducer, dashboards: dashboardsReducer },
    preloadedState: {
      panels: { ...initialPanels(), items: [group] } as never,
    },
  });
}

describe("deletePanel on a group", () => {
  afterEach(() => {
    setLayoutFlush(null);
    jest.restoreAllMocks();
  });

  it("waits for the layout flush before the DELETE request", async () => {
    const order: string[] = [];
    let release!: () => void;
    setLayoutFlush(
      () =>
        new Promise<"ok">((resolve) => {
          order.push("flush-start");
          release = () => {
            order.push("flush-done");
            resolve("ok");
          };
        }),
    );
    jest.spyOn(panelService, "deletePanel").mockImplementation(async () => {
      order.push("delete");
    });
    jest.spyOn(dashboardService, "fetchDashboards").mockResolvedValue([]);
    const store = makeStore();
    // @ts-expect-error — test store has fewer slices than the full RootState
    const pending = store.dispatch(deletePanel({ panelId: "g", dashboardId: "d1" }));
    await Promise.resolve();
    expect(order).toEqual(["flush-start"]);
    release();
    await pending;
    expect(order).toEqual(["flush-start", "flush-done", "delete"]);
  });

  it("a failed flush stops the delete and leaves the group in place", async () => {
    setLayoutFlush(() => Promise.resolve("failed"));
    const del = jest.spyOn(panelService, "deletePanel").mockResolvedValue(undefined);
    const store = makeStore();
    // @ts-expect-error — test store has fewer slices than the full RootState
    const result = await store.dispatch(deletePanel({ panelId: "g", dashboardId: "d1" }));
    expect(del).not.toHaveBeenCalled();
    expect((result as { payload: string }).payload).toMatch(/layout changes could not be saved/i);
    expect(store.getState().panels.items.map((p) => p.id)).toEqual(["g"]);
  });

  it("a plain (non-group) delete never touches the flush", async () => {
    const flush = jest.fn(() => Promise.resolve("ok" as const));
    setLayoutFlush(flush);
    jest.spyOn(panelService, "deletePanel").mockResolvedValue(undefined);
    const store = configureStore({
      reducer: { panels: panelsReducer, dashboards: dashboardsReducer },
      preloadedState: {
        panels: {
          ...initialPanels(),
          items: [makeTextPanel({ id: "t", dashboardId: "d1" })],
        } as never,
      },
    });
    // @ts-expect-error — test store has fewer slices than the full RootState
    await store.dispatch(deletePanel({ panelId: "t", dashboardId: "d1" }));
    expect(flush).not.toHaveBeenCalled();
  });
});
