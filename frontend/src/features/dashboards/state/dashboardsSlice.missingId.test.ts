import {
  applyProposal,
  createDashboard,
  dashboardRemoved,
  dashboardsReducer,
  duplicateDashboard,
  fetchDashboards,
  importDashboard,
  setSelectedDashboardId,
} from "./dashboardsSlice";
import { getMostRecentDashboardId } from "./dashboardsSliceHelpers";
import { defaultAppearance, defaultLayout, defaultMeta } from "../test/dashboardsSliceFixtures";

// HEL-2135 D3: a missing dashboard id never becomes `selectedDashboardId`; it is stored as `null`, the state the shell
// already handles (no panel fetch, the "No dashboard open" empty state). Every write of the selection is covered.

jest.mock("../services/dashboardService", () =>
  require("../test/dashboardsSliceMockFactories").dashboardServiceMock(),
);

const dash = (id: string) => ({
  id,
  name: id,
  meta: defaultMeta,
  appearance: defaultAppearance,
  layout: defaultLayout,
});
// What a response with no id looks like at runtime: the typed `id` is simply absent.
const idLess = {
  name: "no id",
  meta: defaultMeta,
  appearance: defaultAppearance,
  layout: defaultLayout,
} as never;

const withSelection = (id: string) =>
  dashboardsReducer(
    dashboardsReducer(undefined, { type: "@@INIT" }),
    fetchDashboards.fulfilled([dash(id)], "r", undefined),
  );

describe("dashboardsSlice never selects a missing dashboard id", () => {
  it("starts from a real selection", () => {
    expect(withSelection("d1").selectedDashboardId).toBe("d1");
  });

  it.each([
    ["createDashboard.fulfilled", () => createDashboard.fulfilled(idLess, "r", { name: "n" })],
    [
      "duplicateDashboard.fulfilled",
      () => duplicateDashboard.fulfilled({ dashboard: idLess, panels: [] } as never, "r", "d1"),
    ],
    [
      "importDashboard.fulfilled",
      () => importDashboard.fulfilled({ dashboard: idLess, panels: [] } as never, "r", {} as never),
    ],
    [
      "applyProposal.fulfilled",
      () => applyProposal.fulfilled({ dashboard: idLess, panels: [] } as never, "r", {} as never),
    ],
  ])("%s with no id selects nothing", (_name, action) => {
    const next = dashboardsReducer(withSelection("d1"), action());
    expect(next.selectedDashboardId).toBeNull();
  });

  it.each([
    ["undefined", undefined],
    ["an empty string", ""],
    ['the string "undefined"', "undefined"],
    ['the string "null"', "null"],
  ])("setSelectedDashboardId(%s) stores null", (_label, value) => {
    const next = dashboardsReducer(withSelection("d1"), setSelectedDashboardId(value as never));
    expect(next.selectedDashboardId).toBeNull();
  });

  it("setSelectedDashboardId keeps a real id and null", () => {
    const a = dashboardsReducer(withSelection("d1"), setSelectedDashboardId("d2"));
    expect(a.selectedDashboardId).toBe("d2");
    expect(dashboardsReducer(a, setSelectedDashboardId(null)).selectedDashboardId).toBeNull();
  });

  it("a load target of the string undefined is not selected", () => {
    const next = dashboardsReducer(
      dashboardsReducer(undefined, { type: "@@INIT" }),
      fetchDashboards.fulfilled([dash("d1")], "r", undefined, { loadTarget: "undefined" } as never),
    );
    expect(next.selectedDashboardId).toBeNull();
  });

  it("removing the selected dashboard reselects a real id or null", () => {
    const two = dashboardsReducer(
      dashboardsReducer(undefined, { type: "@@INIT" }),
      fetchDashboards.fulfilled([dash("d1"), dash("d2")], "r", undefined),
    );
    expect(dashboardsReducer(two, dashboardRemoved("d1")).selectedDashboardId).toBe("d2");
    expect(
      dashboardsReducer(withSelection("d1"), dashboardRemoved("d1")).selectedDashboardId,
    ).toBeNull();
  });

  it("getMostRecentDashboardId never returns the text of a missing id", () => {
    expect(getMostRecentDashboardId([dash("undefined")])).toBeNull();
    expect(getMostRecentDashboardId([dash("null"), dash("d2")])).toBeNull();
    expect(getMostRecentDashboardId([idLess, dash("d2")])).toBeNull();
    expect(getMostRecentDashboardId([dash("d2")])).toBe("d2");
  });
});
