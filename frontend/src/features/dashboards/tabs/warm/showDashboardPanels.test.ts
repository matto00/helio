import { fetchPanels as fetchPanelsRequest } from "../../../panels/services/panelService";
import { dash, makeTabsStore, tab } from "../../../../test/tabsTestStore";
import { currentGeneration, resetOutputFreshness } from "../../../panels/state/outputFreshness";
import type { DashboardChange, DashboardTab } from "../tabTypes";
import {
  clearWarmState,
  getListEntry,
  retainTab,
  setListEntry,
  setWarmStoreForTests,
} from "./warmCache";
import { WARM_MAX, WARM_TTL_MS } from "./warmConfig";
import { showDashboardPanels } from "./showDashboardPanels";
import { MemoryWarmStore } from "./warmStore";
import { ago, panelsA, panelsB, signal } from "../../test/showDashboardPanelsFixtures";

jest.mock("../../../panels/services/panelService", () =>
  require("../../test/showDashboardPanelsMockFactories").panelServiceMock(),
);
jest.mock("../dashboardChangesService", () =>
  require("../../test/showDashboardPanelsMockFactories").dashboardChangesServiceMock(),
);
jest.mock("../../../auth/services/authService", () =>
  require("../../test/showDashboardPanelsMockFactories").authServiceMock(),
);

const fetchPanelsMock = jest.mocked(fetchPanelsRequest);

/** Tab "a" was left `leftAgoMs` ago; "b" is on screen with its panels loaded. */
function scene(
  opts: {
    leftAgoMs?: number;
    otherTabs?: DashboardTab[];
    signalOver?: Partial<DashboardChange>;
  } = {},
) {
  const tabs = [
    tab("a", ago(opts.leftAgoMs ?? 60_000)),
    tab("b", ago(1_000)),
    ...(opts.otherTabs ?? []),
  ];
  const harness = makeTabsStore({
    dashboards: [dash("a"), dash("b"), ...(opts.otherTabs ?? []).map((t) => dash(t.id))],
    tabs,
    activeId: "a",
    selected: "a",
    panels: { items: panelsB, loadedDashboardId: "b" },
    changeSignals: { a: signal("a", opts.signalOver) },
  });
  // "a" was captured 30 min ago as part of leaving it.
  setListEntry("a", { panels: panelsA, contentCapturedAt: Date.now() - 30 * 60_000 });
  return harness;
}

beforeEach(async () => {
  await clearWarmState();
  resetOutputFreshness();
  setWarmStoreForTests(new MemoryWarmStore());
  fetchPanelsMock.mockReset();
  fetchPanelsMock.mockImplementation(async (id) => (id === "a" ? panelsA : panelsB));
});

describe("showDashboardPanels (HEL-1575 D4)", () => {
  it("a warm tab restores its panel list with NO request", async () => {
    const { dispatch, getState } = scene();
    await dispatch(showDashboardPanels("a"));
    expect(fetchPanelsMock).not.toHaveBeenCalled();
    expect(getState().panels.items).toEqual(panelsA);
    expect(getState().panels.loadedDashboardId).toBe("a");
    expect(getState().panels.status).toBe("succeeded");
  });

  it("a restore applies the same resets as fetchPanels.pending (interaction state, cross-filter)", async () => {
    const { dispatch, getState } = scene();
    await dispatch(showDashboardPanels("a"));
    expect(getState().panels.interactionState).toEqual({});
    expect(getState().panels.crossFilter).toBeNull();
  });

  it("after the TTL the tab still exists but refetches on activation", async () => {
    const { dispatch, getState } = scene({ leftAgoMs: WARM_TTL_MS + 5_000 });
    await dispatch(showDashboardPanels("a"));
    expect(fetchPanelsMock).toHaveBeenCalledWith("a");
    expect(getState().dashboardTabs.tabs.map((t) => t.id)).toContain("a");
  });

  it("after the TTL the tab's held rows are void too: its Outputs are invalidated even inside the remount grace", async () => {
    const { dispatch } = scene({ leftAgoMs: WARM_TTL_MS + 5_000 });
    retainTab("a", panelsA);
    const before = currentGeneration("o1");
    await dispatch(showDashboardPanels("a"));
    expect(currentGeneration("o1")).toBeGreaterThan(before);
  });

  it(`a tab beyond the ${WARM_MAX} most recently used is cold and fetches`, async () => {
    const others = Array.from({ length: WARM_MAX }, (_, i) => tab(`x${i}`, ago(10 + i)));
    const { dispatch } = scene({ otherTabs: others });
    await dispatch(showDashboardPanels("a"));
    expect(fetchPanelsMock).toHaveBeenCalledWith("a");
  });

  it("a content change since the capture fetches", async () => {
    const { dispatch, getState } = scene({ signalOver: { contentUpdatedAt: ago(1_000) } });
    await dispatch(showDashboardPanels("a"));
    expect(fetchPanelsMock).toHaveBeenCalledWith("a");
    // the invalid copy was dropped; the list now held is the fresh fetch's, dated at its start
    expect(getListEntry("a")?.contentCapturedAt).toBeGreaterThan(Date.now() - 5_000);
    expect(getState().panels.loadedDashboardId).toBe("a");
  });

  it("the user's own write covers a content time after the capture: still warm", async () => {
    // own write 5 s ago (+ slack) covers the 10 s-old content time
    const own = ago(5_000);
    const harness = makeTabsStore({
      dashboards: [dash("a"), dash("b")],
      tabs: [{ id: "a", lastViewedAt: ago(60_000), ownWriteAt: own }, tab("b", ago(1_000))],
      activeId: "a",
      selected: "a",
      panels: { items: panelsB, loadedDashboardId: "b" },
      changeSignals: { a: signal("a", { contentUpdatedAt: ago(10_000) }) },
    });
    setListEntry("a", { panels: panelsA, contentCapturedAt: Date.now() - 30 * 60_000 });
    await harness.dispatch(showDashboardPanels("a"));
    expect(fetchPanelsMock).not.toHaveBeenCalled();
  });
});
