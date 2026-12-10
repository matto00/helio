import { configureStore } from "@reduxjs/toolkit";

import { dashboardsReducer } from "../../dashboards/state/dashboardsSlice";
import { updatePanelGroup as updatePanelGroupRequest } from "../services/panelService";
import { updatePanelGroup } from "./panelGroupThunks";
import { setLayoutFlush } from "./layoutFlushRegistry";
import type { Panel } from "../types/panel";

jest.mock("../services/panelService", () => ({ updatePanelGroup: jest.fn() }));

const request = updatePanelGroupRequest as jest.MockedFunction<typeof updatePanelGroupRequest>;
const layoutOf = (...ids: string[]) => ({
  lg: ids.map((panelId, i) => ({ panelId, x: 0, y: i * 5, w: 4, h: 5 })),
  md: [],
  sm: [],
  xs: [],
});

function makeStore(version: number) {
  const store = configureStore({ reducer: { dashboards: dashboardsReducer } });
  store.dispatch({
    type: "dashboards/fetchDashboards/fulfilled",
    payload: [
      {
        id: "d1",
        name: "D",
        layout: layoutOf("a", "b"),
        layoutVersion: version,
        meta: { createdBy: "u", createdAt: "t", lastUpdated: "t" },
        appearance: {},
      },
    ],
    meta: { arg: undefined, requestId: "r", requestStatus: "fulfilled" },
  });
  return store;
}

describe("updatePanelGroup (HEL-2028 in-flight save, then membership write)", () => {
  beforeEach(() => request.mockReset());
  afterEach(() => setLayoutFlush(null));

  it("awaits the layout flush BEFORE the membership request, so a staged drag is persisted first", async () => {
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
    request.mockImplementation(async () => {
      order.push("request");
      return { id: "g", type: "group" } as unknown as Panel;
    });
    const store = makeStore(3);
    const pending = store.dispatch(
      updatePanelGroup({
        dashboardId: "d1",
        panelId: "g",
        config: { members: [{ panelId: "a" }, { panelId: "b" }] },
      }) as never,
    ) as unknown as Promise<unknown>;
    await Promise.resolve();
    expect(order).toEqual(["flush-start"]); // the request has not been sent while the save is in flight
    release();
    await pending;
    expect(order).toEqual(["flush-start", "flush-done", "request"]);
  });

  it("an arrangement-only write never waits for the layout flush", async () => {
    const flushLayout = jest.fn(() => new Promise<"ok">(() => undefined));
    setLayoutFlush(flushLayout);
    request.mockResolvedValue({ id: "g", type: "group" } as unknown as Panel);
    const store = makeStore(3);
    await store.dispatch(
      updatePanelGroup({
        dashboardId: "d1",
        panelId: "g",
        config: { arrangement: "stack" },
      }) as never,
    );
    expect(flushLayout).not.toHaveBeenCalled();
    expect(request).toHaveBeenCalledWith("g", { arrangement: "stack" });
  });

  it("adopts the echoed layout AND its version, so the next layout save carries the current version", async () => {
    request.mockResolvedValue({
      id: "g",
      type: "group",
      dashboardLayout: { layout: layoutOf("g"), layoutVersion: 4 },
    } as unknown as Panel);
    const store = makeStore(3);
    await store.dispatch(
      updatePanelGroup({
        dashboardId: "d1",
        panelId: "g",
        config: { members: [{ panelId: "a" }, { panelId: "b" }] },
      }) as never,
    );
    const dashboard = store.getState().dashboards.items[0];
    expect(dashboard.layoutVersion).toBe(4);
    expect(dashboard.layout.lg.map((i) => i.panelId)).toEqual(["g"]);
  });

  it("rejects with the server's message so the editor can show it", async () => {
    request.mockRejectedValue({ response: { data: { message: "Member panel not found" } } });
    const store = makeStore(3);
    const result = await store.dispatch(
      updatePanelGroup({
        dashboardId: "d1",
        panelId: "g",
        config: { members: [{ panelId: "x" }, { panelId: "y" }] },
      }) as never,
    );
    expect((result as { payload: string }).payload).toBe("Member panel not found");
  });

  it("a failed layout flush aborts the membership write with a visible message and sends nothing", async () => {
    setLayoutFlush(() => Promise.resolve("failed"));
    const store = makeStore(3);
    const result = await store.dispatch(
      updatePanelGroup({
        dashboardId: "d1",
        panelId: "g",
        config: { members: [{ panelId: "a" }, { panelId: "b" }] },
      }) as never,
    );
    expect(request).not.toHaveBeenCalled();
    expect((result as { payload: string }).payload).toMatch(/layout changes could not be saved/i);
    // the unsaved layout is untouched (no adoption overwrote it)
    expect(store.getState().dashboards.items[0].layout.lg.map((i) => i.panelId)).toEqual([
      "a",
      "b",
    ]);
  });

  it("puts no function in the action: the serializable check logs nothing on pending or fulfilled (CR 9)", async () => {
    const spy = jest.spyOn(console, "error").mockImplementation(() => undefined);
    request.mockResolvedValue({ id: "g", type: "group" } as unknown as Panel);
    const store = makeStore(3);
    await store.dispatch(
      updatePanelGroup({
        dashboardId: "d1",
        panelId: "g",
        config: { members: [{ panelId: "a" }, { panelId: "b" }] },
      }) as never,
    );
    const logged = spy.mock.calls.map((c) => String(c[0]));
    spy.mockRestore();
    expect(logged.filter((m) => m.includes("non-serializable"))).toEqual([]);
  });
});
