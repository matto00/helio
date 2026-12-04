import { updatePanelsBatch } from "../../../panels/state/panelsSlice";
import { makeTabsStore, tab } from "../../../../test/tabsTestStore";
import { outputPanel, storedEntry } from "../../../../test/warmFixtures";
import { selectTabHasChanged } from "../dashboardTabsSelectors";
import { changeSignalsReceived } from "../dashboardTabsSlice";
import { clearAuth } from "../../../auth/state/authSlice";
import { resetOutputFreshness } from "../../../panels/state/outputFreshness";
import {
  clearWarmState,
  getOwnWriteAt,
  getWarmStore,
  setListEntry,
  setWarmStoreForTests,
} from "./warmCache";
import { MemoryWarmStore, warmKey } from "./warmStore";
import { fetchPanels as fetchPanelsRequest } from "../../../panels/services/panelService";
import { deleteOutput } from "../../../pipelines/state/outputsSlice";
import { deletePipeline } from "../../../pipelines/state/pipelinesSlice";
import { deleteSource } from "../../../sources/state/sourcesSlice";
import { getListEntry } from "./warmCache";
import { ago, panel, d } from "../../test/warmListenersFixtures";

jest.mock("../../../panels/services/panelService", () =>
  require("../../test/warmListenersMockFactories").panelServiceMock(),
);
jest.mock("../dashboardChangesService", () =>
  require("../../test/warmListenersMockFactories").dashboardChangesServiceMock(),
);
jest.mock("../../../auth/services/authService", () =>
  require("../../test/warmListenersMockFactories").authServiceMock(),
);

const fetchPanelsMock = jest.mocked(fetchPanelsRequest);

beforeEach(async () => {
  await clearWarmState();
  resetOutputFreshness();
  setWarmStoreForTests(new MemoryWarmStore());
  fetchPanelsMock.mockReset();
});

describe("own-write scenarios (design D4/D7, review note: dot vs warm)", () => {
  it("own edit, leave, a run on A: the dot DOES show (own writes never hide new data)", () => {
    const harness = makeTabsStore({
      dashboards: [d("A"), d("B")],
      tabs: [tab("A", ago(60_000)), tab("B", ago(1_000))],
      activeId: "B",
      selected: "B",
    });
    harness.dispatch(updatePanelsBatch.fulfilled({ panels: [panel("pa", "A")] }, "r", {} as never));
    harness.dispatch(
      changeSignalsReceived({
        items: [
          {
            dashboardId: "A",
            contentUpdatedAt: ago(10_000),
            dataUpdatedAt: ago(1_000),
            outputs: [{ outputId: "o1", dataUpdatedAt: ago(1_000) }],
          },
        ],
        serverOffsetMs: 0,
      }),
    );
    expect(selectTabHasChanged(harness.getState(), "A")).toBe(true);
  });

  it("patches a stored browser copy's ownWriteAt when a write lands after the tab was left", async () => {
    const harness = makeTabsStore({
      dashboards: [d("A"), d("B")],
      tabs: [tab("A", ago(60_000)), tab("B")],
      activeId: "B",
      selected: "B",
    });
    await getWarmStore().write(
      storedEntry({ dashboardId: "A", lastViewedAt: Date.now(), ownWriteAt: null }),
    );
    harness.dispatch(updatePanelsBatch.fulfilled({ panels: [panel("pa", "A")] }, "r", {} as never));
    await new Promise((r) => setTimeout(r, 0));
    const stored = await getWarmStore().read("user-1", "A");
    expect(stored?.ownWriteAt).toBe(getOwnWriteAt("A"));
  });
});

describe("clearAuth clears the warm state (design D5, logout and the 401 path)", () => {
  it("empties memory, own writes and retentions, and deletes the stored copy", async () => {
    const raw = new MemoryWarmStore();
    setWarmStoreForTests(raw);
    const harness = makeTabsStore({
      dashboards: [d("A")],
      tabs: [tab("A")],
      activeId: "A",
      selected: "A",
    });
    setListEntry("A", { panels: [panel("pa", "A")], contentCapturedAt: 1 });
    harness.dispatch(updatePanelsBatch.fulfilled({ panels: [panel("pa", "A")] }, "r", {} as never));
    await raw.put(warmKey("user-1", "A"), storedEntry({ dashboardId: "A" }));
    harness.dispatch(clearAuth());
    await new Promise((r) => setTimeout(r, 0));
    expect(getOwnWriteAt("A")).toBeNull();
    expect(await raw.entries()).toEqual([]);
  });
});

describe("client-side deletes drop the affected warm copies (design D6 known gap)", () => {
  async function seed() {
    const harness = makeTabsStore({
      dashboards: [d("A"), d("B")],
      tabs: [tab("A", ago(60_000)), tab("B", ago(60_000))],
      activeId: "A",
      selected: "A",
    });
    setListEntry("A", { panels: [outputPanel("pa", "A", "o1")], contentCapturedAt: 1 });
    setListEntry("B", { panels: [outputPanel("pb", "B", "o2")], contentCapturedAt: 1 });
    await getWarmStore().write(
      storedEntry({
        dashboardId: "A",
        lastViewedAt: Date.now(),
        panels: [outputPanel("pa", "A", "o1")],
      }),
    );
    await getWarmStore().write(
      storedEntry({
        dashboardId: "B",
        lastViewedAt: Date.now(),
        panels: [outputPanel("pb", "B", "o2")],
      }),
    );
    return harness;
  }

  it("deleteOutput drops only the dashboards that bind that Output (memory and browser store)", async () => {
    const harness = await seed();
    harness.dispatch(
      deleteOutput.fulfilled({ outputId: "o1", pipelineId: "pipe" }, "r", {
        outputId: "o1",
        pipelineId: "pipe",
      }),
    );
    await new Promise((r) => setTimeout(r, 0));
    expect(getListEntry("A")).toBeUndefined();
    expect(getListEntry("B")).toBeDefined();
    expect(await getWarmStore().read("user-1", "A")).toBeUndefined();
    expect(await getWarmStore().read("user-1", "B")).toBeDefined();
  });

  it.each([
    ["deleteSource", () => deleteSource.fulfilled("src", "r", "src")],
    ["deletePipeline", () => deletePipeline.fulfilled("pipe" as never, "r", "pipe" as never)],
  ])("%s (Outputs not enumerable client-side) drops every warm copy", async (_name, make) => {
    const harness = await seed();
    harness.dispatch(make() as never);
    await new Promise((r) => setTimeout(r, 0));
    expect(getListEntry("A")).toBeUndefined();
    expect(getListEntry("B")).toBeUndefined();
    expect(await getWarmStore().read("user-1", "B")).toBeUndefined();
  });
});
