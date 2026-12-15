import { configureStore } from "@reduxjs/toolkit";

import {
  applyProposal,
  createDashboard,
  duplicateDashboard,
  fetchDashboards,
  importDashboard,
} from "./dashboardsThunks";
import { dashboardsReducer } from "./dashboardsSlice";
import * as dashboardService from "../services/dashboardService";
import * as proposalService from "../services/proposalService";
import { defaultAppearance, defaultLayout, defaultMeta } from "../test/dashboardsSliceFixtures";

// HEL-2135 D3: the reducer ignores a dashboard with no id and stays pure, so the REFUSAL is reported here, from the thunk
// that received the response: one console.error naming the source, and the item never reaches the reducer.

jest.mock("../services/dashboardService", () => ({
  createDashboard: jest.fn(),
  duplicateDashboard: jest.fn(),
  importDashboard: jest.fn(),
  fetchDashboards: jest.fn(),
}));
jest.mock("../services/proposalService", () => ({ applyDashboardProposal: jest.fn() }));

const idLess = {
  name: "no id",
  meta: defaultMeta,
  appearance: defaultAppearance,
  layout: defaultLayout,
} as never;
const real = { ...(idLess as object), id: "d1" } as never;

function makeStore() {
  return configureStore({
    reducer: { dashboards: dashboardsReducer },
  });
}

describe("dashboard thunks report a response with no dashboard id", () => {
  let errorSpy: jest.SpyInstance;
  beforeEach(() => {
    errorSpy = jest.spyOn(console, "error").mockImplementation(() => undefined);
  });
  afterEach(() => errorSpy.mockRestore());

  it.each([
    [
      "createDashboard",
      () => jest.mocked(dashboardService.createDashboard).mockResolvedValue(idLess),
      (store: ReturnType<typeof makeStore>) =>
        store.dispatch(createDashboard({ name: "n" }) as never),
    ],
    [
      "duplicateDashboard",
      () =>
        jest
          .mocked(dashboardService.duplicateDashboard)
          .mockResolvedValue({ dashboard: idLess, panels: [] } as never),
      (store: ReturnType<typeof makeStore>) => store.dispatch(duplicateDashboard("d1") as never),
    ],
    [
      "importDashboard",
      () =>
        jest
          .mocked(dashboardService.importDashboard)
          .mockResolvedValue({ dashboard: idLess, panels: [] } as never),
      (store: ReturnType<typeof makeStore>) =>
        store.dispatch(importDashboard({} as never) as never),
    ],
    [
      "applyProposal",
      () =>
        jest
          .mocked(proposalService.applyDashboardProposal)
          .mockResolvedValue({ dashboard: idLess, panels: [] } as never),
      (store: ReturnType<typeof makeStore>) => store.dispatch(applyProposal({} as never) as never),
    ],
  ])("%s logs once and adds no row", async (name, arrange, run) => {
    arrange();
    const store = makeStore();
    await run(store);
    expect(store.getState().dashboards.items).toHaveLength(0);
    expect(errorSpy).toHaveBeenCalledTimes(1);
    expect(String(errorSpy.mock.calls[0][0])).toMatch(/no dashboard id/i);
    expect(String(errorSpy.mock.calls[0][0])).toContain(name);
  });

  it("fetchDashboards logs the dropped item once and keeps the real one", async () => {
    jest
      .mocked(dashboardService.fetchDashboards)
      .mockResolvedValue([real, idLess, { ...(real as object), id: "undefined" } as never]);
    const store = makeStore();
    await store.dispatch(fetchDashboards() as never);
    expect(store.getState().dashboards.items.map((d) => d.id)).toEqual(["d1"]);
    expect(errorSpy).toHaveBeenCalledTimes(2);
    expect(String(errorSpy.mock.calls[0][0])).toContain("fetchDashboards");
  });
});
