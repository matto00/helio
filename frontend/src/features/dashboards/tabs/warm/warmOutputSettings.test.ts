// HEL-2172: a warm copy (stored in the browser, or held in memory) never restores an Output's older settings. The two rules of
// design D2, each against `knownSettingsAt(O) = max(the change signal's settingsUpdatedAt, this tab's own save time)`:
//  - metadata rule (applyWarmEntry, owner copies): O's stored metadata is not seeded when it is older than that;
//  - window rule (applyWarmEntry AND restoreFromMemory): O's row window is dropped when it was captured before that.
// The rest of the copy (the panel list, other Outputs) still restores warm.
import { dash, makeTabsStore, tab } from "../../../../test/tabsTestStore";
import {
  makeOutput,
  outputPanel,
  settledWindow,
  storedEntry,
  storedWindow,
} from "../../../../test/warmFixtures";
import { currentGeneration, resetOutputFreshness } from "../../../panels/state/outputFreshness";
import { getOutputMetaCached } from "../../../panels/state/outputMetaCache";
import {
  recordAllOutputSettingsChanged,
  recordOutputSettingsSaved,
  resetLocalOutputSettings,
} from "../../../panels/state/localOutputSettings";
import { paginationHydrated } from "../../../panels/state/panelsSlice";
import type { DashboardChange } from "../tabTypes";
import { ago, signal as listSignal } from "../../test/showDashboardPanelsFixtures";
import { clearWarmState, getListEntry, setListEntry, setWarmStoreForTests } from "./warmCache";
import { showDashboardPanels } from "./showDashboardPanels";
import { isWindowFresh } from "./warmValidity";
import { applyWarmEntry } from "./warmRestore";
import { MemoryWarmStore } from "./warmStore";

jest.mock("../../../panels/services/panelService", () =>
  require("../../test/showDashboardPanelsMockFactories").panelServiceMock(),
);
jest.mock("../dashboardChangesService", () =>
  require("../../test/showDashboardPanelsMockFactories").dashboardChangesServiceMock(),
);
jest.mock("../../../auth/services/authService", () =>
  require("../../test/showDashboardPanelsMockFactories").authServiceMock(),
);

const iso = (ms: number) => new Date(ms).toISOString();
const CAPTURED = 6_000;
const META_SAVED = 5_000;

function signal(settings: Record<string, number | undefined>): DashboardChange {
  return {
    dashboardId: "d1",
    contentUpdatedAt: iso(1_000),
    dataUpdatedAt: null,
    outputs: Object.entries(settings).map(([outputId, at]) => ({
      outputId,
      dataUpdatedAt: null,
      ...(at === undefined ? {} : { settingsUpdatedAt: iso(at) }),
    })),
  };
}

function stored() {
  const panels = [outputPanel("p1", "d1", "o1"), outputPanel("p2", "d1", "o2")];
  const meta = (id: string) => ({ ...makeOutput(id), updatedAt: iso(META_SAVED) });
  return storedEntry({
    dashboardId: "d1",
    contentCapturedAt: 5_000,
    panels,
    outputMeta: { o1: meta("o1"), o2: meta("o2") },
    runBaseline: {},
    rows: { p1: storedWindow("o1", CAPTURED, 0), p2: storedWindow("o2", CAPTURED, 0) },
  });
}

function restore(sig: DashboardChange) {
  const { dispatch, getState } = makeTabsStore({});
  const applied = applyWarmEntry({
    dispatch,
    entry: stored(),
    signal: sig,
    tabOwnWriteAt: null,
    scope: "output",
  });
  return { applied, windows: Object.keys(getState().panels.paginationState).sort() };
}

beforeEach(async () => {
  await clearWarmState();
  resetOutputFreshness();
  resetLocalOutputSettings();
  setWarmStoreForTests(new MemoryWarmStore());
});

describe("isWindowFresh against an Output's settings time", () => {
  it("drops a window captured before the Output's settings were saved, keeps one captured at or after", () => {
    expect(isWindowFresh(CAPTURED, "o1", signal({ o1: CAPTURED + 1 }))).toBe(false);
    expect(isWindowFresh(CAPTURED, "o1", signal({ o1: CAPTURED }))).toBe(true);
    expect(isWindowFresh(CAPTURED, "o1", signal({ o1: CAPTURED - 1 }))).toBe(true);
  });

  it("reads a signal entry without the field (an older server) as no settings time", () => {
    expect(isWindowFresh(CAPTURED, "o1", signal({ o1: undefined }))).toBe(true);
  });

  it("a save made in this tab drops the window even while the held signals predate it", () => {
    recordOutputSettingsSaved("o1", CAPTURED + 1);
    expect(isWindowFresh(CAPTURED, "o1", signal({ o1: undefined }))).toBe(false);
    expect(isWindowFresh(CAPTURED, "o2", signal({ o2: undefined }))).toBe(true);
  });
});

describe("applyWarmEntry: metadata rule and window rule (D2)", () => {
  it("an unchanged dashboard restores every piece warm", () => {
    const { applied, windows } = restore(signal({ o1: META_SAVED, o2: META_SAVED }));
    expect(applied).toBe(true);
    expect(getOutputMetaCached("o1")?.id).toBe("o1");
    expect(getOutputMetaCached("o2")?.id).toBe("o2");
    expect(getListEntry("d1")?.panels).toHaveLength(2);
    expect(windows).toEqual(["p1", "p2"]);
  });

  it("a settings save by someone else drops only that Output's metadata and window; the list stays warm", () => {
    const { dispatch, getState } = makeTabsStore({});
    const applied = applyWarmEntry({
      dispatch,
      entry: stored(),
      signal: signal({ o1: CAPTURED + 1_000, o2: META_SAVED }),
      tabOwnWriteAt: null,
      scope: "output",
    });
    expect(applied).toBe(true);
    expect(getListEntry("d1")?.panels).toHaveLength(2);
    expect(Object.keys(getState().panels.paginationState)).toEqual(["p2"]);
    // o2's metadata was seeded (retained by the restore's tab hold); o1's was not.
    expect(getOutputMetaCached("o2")?.id).toBe("o2");
    expect(getOutputMetaCached("o1")).toBeUndefined();
  });

  it("metadata saved after the copy's window was captured (a copy captured AFTER a save that still held older metadata) is not seeded", () => {
    // The window was captured at 6000, after the save at 5500, but the metadata inside the copy is the pre-save one (5000).
    const entry = stored();
    entry.outputMeta.o1 = { ...entry.outputMeta.o1, updatedAt: iso(5_000) };
    const { dispatch } = makeTabsStore({});
    applyWarmEntry({
      dispatch,
      entry,
      signal: signal({ o1: 5_500, o2: META_SAVED }),
      tabOwnWriteAt: null,
      scope: "output",
    });
    expect(getOutputMetaCached("o1")).toBeUndefined();
    expect(getOutputMetaCached("o2")?.id).toBe("o2");
  });

  it("a save made in this tab counts although the held signal predates it", () => {
    recordOutputSettingsSaved("o1", CAPTURED + 1_000);
    const { applied, windows } = restore(signal({ o1: META_SAVED, o2: META_SAVED }));
    expect(applied).toBe(true);
    expect(windows).toEqual(["p2"]);
    expect(getOutputMetaCached("o1")).toBeUndefined();
  });

  it("the floor (a patch-set or proposal apply that named no Output) drops every window and stored metadata taken before it, not the list", () => {
    recordAllOutputSettingsChanged(CAPTURED + 1_000);
    const { applied, windows } = restore(signal({ o1: META_SAVED, o2: META_SAVED }));
    expect(applied).toBe(true);
    expect(windows).toEqual([]);
    expect(getListEntry("d1")?.panels).toHaveLength(2);
    expect(getOutputMetaCached("o1")).toBeUndefined();
    expect(getOutputMetaCached("o2")).toBeUndefined();
  });

  it("the window is dropped BEFORE the restamp: a dropped window never comes back with the current generation", () => {
    recordOutputSettingsSaved("o1", CAPTURED + 1_000);
    const { dispatch, getState } = makeTabsStore({});
    applyWarmEntry({
      dispatch,
      entry: stored(),
      signal: signal({ o1: META_SAVED, o2: META_SAVED }),
      tabOwnWriteAt: null,
      scope: "output",
    });
    expect(getState().panels.paginationState.p1).toBeUndefined();
    expect(getState().panels.paginationState.p2?.generation).toBe(currentGeneration("o2"));
  });

  it("a panel-scope copy (a shared dashboard) drops a settings-stale window too", () => {
    const { dispatch, getState } = makeTabsStore({});
    const entry = { ...stored(), readScope: "panel" as const, outputMeta: {} };
    applyWarmEntry({
      dispatch,
      entry,
      signal: signal({ o1: CAPTURED + 1_000, o2: undefined }),
      tabOwnWriteAt: null,
      scope: "panel",
    });
    expect(Object.keys(getState().panels.paginationState)).toEqual(["p2"]);
  });
});

describe("restoreFromMemory: window rule (D2)", () => {
  function scene(sig: DashboardChange) {
    const harness = makeTabsStore({
      dashboards: [dash("a"), dash("b")],
      tabs: [tab("a", ago(60_000)), tab("b", ago(1_000))],
      activeId: "a",
      selected: "a",
      panels: { items: [], loadedDashboardId: "b" },
      changeSignals: { a: { ...listSignal("a"), outputs: sig.outputs } },
    });
    const two = [outputPanel("pa1", "a", "o1"), outputPanel("pa2", "a", "o2")];
    setListEntry("a", { panels: two, contentCapturedAt: Date.now() });
    harness.dispatch(
      paginationHydrated({
        pa1: settledWindow("o1", Date.now() - 20_000),
        pa2: settledWindow("o2", Date.now() - 20_000),
      }),
    );
    return harness;
  }

  it("invalidates only the window of an Output whose settings were saved after it was captured", async () => {
    const harness = scene({
      ...signal({}),
      outputs: [
        { outputId: "o1", dataUpdatedAt: null, settingsUpdatedAt: ago(5_000) },
        { outputId: "o2", dataUpdatedAt: null, settingsUpdatedAt: ago(60_000) },
      ],
    });
    const before = { o1: currentGeneration("o1"), o2: currentGeneration("o2") };
    await harness.dispatch(showDashboardPanels("a"));
    expect(currentGeneration("o1")).toBeGreaterThan(before.o1);
    expect(currentGeneration("o2")).toBe(before.o2);
  });

  it("a save made in this tab invalidates the window although the held signals predate it", async () => {
    const harness = scene({
      ...signal({}),
      outputs: [{ outputId: "o1", dataUpdatedAt: null }],
    });
    recordOutputSettingsSaved("o1", Date.now() - 5_000);
    const before = currentGeneration("o1");
    await harness.dispatch(showDashboardPanels("a"));
    expect(currentGeneration("o1")).toBeGreaterThan(before);
  });

  it("an unchanged dashboard keeps every window (no invalidation)", async () => {
    const harness = scene({
      ...signal({}),
      outputs: [{ outputId: "o1", dataUpdatedAt: null, settingsUpdatedAt: ago(60_000) }],
    });
    const before = currentGeneration("o1");
    await harness.dispatch(showDashboardPanels("a"));
    expect(currentGeneration("o1")).toBe(before);
  });
});
