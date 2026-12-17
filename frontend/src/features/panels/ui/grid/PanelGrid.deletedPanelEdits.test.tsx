import { act } from "@testing-library/react";
import { AxiosError, AxiosHeaders } from "axios";

import {
  fetchPanels as fetchPanelsRequest,
  updatePanelsBatch as updatePanelsBatchRequest,
} from "../../services/panelService";
import { AUTO_SAVE_INTERVAL_MS } from "../../hooks/usePanelUpdatesFlush";
import { accumulatePanelUpdate, deletePanel } from "../../state/panelsSlice";
import { renderWithStore } from "../../../../test/renderWithStore";
import { makeTextPanel } from "../../../../test/panelFixtures";
import { PanelGrid } from "./PanelGrid";
import { DESKTOP_WIDTH } from "../../test/PanelGridHelpers";

// HEL-2171: a staged edit of a panel that no longer exists must not ride along in the batch (the server answers 404 for the
// whole batch). Own delete drops it (D1); a 404 answer (another client deleted the panel) reads the SENT dashboard's list once
// and drops only the sent, loaded ids that the complete fresh list no longer holds (D3).

jest.mock("../../services/panelStatusService", () => ({
  fetchDashboardPanelStatus: jest.fn(() => new Promise(() => {})),
}));
jest.mock("react-grid-layout", () => {
  const React = require("react");
  return {
    Responsive: jest.fn(({ children }: { children?: import("react").ReactNode }) =>
      React.createElement("div", { "data-testid": "mock-responsive" }, children),
    ),
  };
});
jest.mock("react-grid-layout/core", () => ({
  ...jest.requireActual("react-grid-layout/core"),
  noCompactor: {},
  createScaledStrategy: jest.fn((scale: number) => ({ __scale: scale })),
}));
jest.mock("../../hooks/usePanelData", () => ({
  usePanelData: () => ({
    data: null,
    rawRows: null,
    headers: null,
    isLoading: false,
    error: null,
    noData: true,
    refresh: jest.fn(),
  }),
}));
jest.mock("../../hooks/usePanelPolling", () => ({ usePanelPolling: jest.fn() }));
jest.mock("../../services/panelService", () => ({
  fetchPanels: jest.fn(),
  updatePanelsBatch: jest.fn(),
  deletePanel: jest.fn().mockResolvedValue(undefined),
}));
jest.mock("../../../dashboards/services/dashboardService", () => ({
  fetchDashboards: jest.fn(),
  updateDashboardLayout: jest.fn().mockResolvedValue({}),
}));

const fetchPanelsMock = jest.mocked(fetchPanelsRequest);
const batchMock = jest.mocked(updatePanelsBatchRequest);

const emptyLayout = { lg: [], md: [], sm: [], xs: [] };
const panelA = makeTextPanel({ id: "A", dashboardId: "d1", title: "Alpha" });
const panelB = makeTextPanel({ id: "B", dashboardId: "d1", title: "Beta" });

function notFound(): AxiosError {
  return new AxiosError("Request failed", "404", undefined, undefined, {
    status: 404,
    statusText: "",
    headers: new AxiosHeaders(),
    config: { headers: new AxiosHeaders() },
    data: {},
  });
}

const sentIds = (call: number) => batchMock.mock.calls[call][0].panels.map((p) => p.id);

function mount(items = [panelA, panelB]) {
  const rendered = renderWithStore(
    <PanelGrid dashboardId="d1" layout={emptyLayout} panels={items} width={DESKTOP_WIDTH} />,
    { panels: { items } },
  );
  return rendered;
}

async function tick() {
  await act(async () => {
    jest.advanceTimersByTime(AUTO_SAVE_INTERVAL_MS + 1_000);
  });
}

describe("a staged edit of a deleted panel", () => {
  beforeEach(() => {
    jest.useFakeTimers();
    fetchPanelsMock.mockReset();
    batchMock.mockReset();
    batchMock.mockResolvedValue({ panels: [] });
  });
  afterEach(() => jest.useRealTimers());

  const stage = (store: ReturnType<typeof mount>["store"], ids: string[]) => {
    act(() => {
      for (const panelId of ids) {
        store.dispatch(accumulatePanelUpdate({ panelId, fields: { title: `New ${panelId}` } }));
      }
    });
  };

  it("D1: deleting A through its own action leaves a batch that carries only B", async () => {
    const { store } = mount();
    stage(store, ["A", "B"]);
    await act(async () => {
      await store.dispatch(deletePanel({ panelId: "A", dashboardId: "d1" }));
    });
    await tick();
    expect(batchMock).toHaveBeenCalledTimes(1);
    expect(sentIds(0)).toEqual(["B"]);
    expect(store.getState().panels.pendingPanelUpdates).toEqual({});
  });

  it("D3: a 404 reads the sent dashboard's list once, drops the vanished id and the next save sends the rest", async () => {
    const { store } = mount();
    stage(store, ["A", "B"]);
    batchMock.mockRejectedValueOnce(notFound());
    fetchPanelsMock.mockResolvedValue([panelB]);
    await tick();
    expect(fetchPanelsMock).toHaveBeenCalledTimes(1);
    expect(fetchPanelsMock).toHaveBeenCalledWith("d1");
    expect(Object.keys(store.getState().panels.pendingPanelUpdates)).toEqual(["B"]);
    await tick();
    expect(sentIds(1)).toEqual(["B"]);
    expect(store.getState().panels.pendingPanelUpdates).toEqual({});
  });

  it("D3: a 404 with every panel still listed drops nothing", async () => {
    const { store } = mount();
    stage(store, ["A", "B"]);
    batchMock.mockRejectedValueOnce(notFound());
    fetchPanelsMock.mockResolvedValue([panelA, panelB]);
    await tick();
    expect(Object.keys(store.getState().panels.pendingPanelUpdates).sort()).toEqual(["A", "B"]);
  });

  it("D3: a failed recovery read drops nothing", async () => {
    const { store } = mount();
    stage(store, ["A", "B"]);
    batchMock.mockRejectedValueOnce(notFound());
    fetchPanelsMock.mockRejectedValue(new Error("offline"));
    await tick();
    expect(Object.keys(store.getState().panels.pendingPanelUpdates).sort()).toEqual(["A", "B"]);
  });

  it("D3: an incomplete (full page) recovery read drops nothing", async () => {
    const { store } = mount();
    stage(store, ["A", "B"]);
    batchMock.mockRejectedValueOnce(notFound());
    const fullPage = [panelB];
    for (let i = 0; i < 199; i += 1)
      fullPage.push(makeTextPanel({ id: `f${i}`, dashboardId: "d1" }));
    fetchPanelsMock.mockResolvedValue(fullPage);
    await tick();
    expect(Object.keys(store.getState().panels.pendingPanelUpdates).sort()).toEqual(["A", "B"]);
  });

  it("D3: a non-404 failure makes no recovery read and drops nothing", async () => {
    const { store } = mount();
    stage(store, ["A", "B"]);
    batchMock.mockRejectedValueOnce(new Error("500"));
    await tick();
    expect(fetchPanelsMock).not.toHaveBeenCalled();
    expect(Object.keys(store.getState().panels.pendingPanelUpdates).sort()).toEqual(["A", "B"]);
  });

  it("D3: staged edits of another dashboard are never dropped by the recovery", async () => {
    const { store } = mount();
    stage(store, ["A", "B", "Y"]);
    batchMock.mockRejectedValueOnce(notFound());
    fetchPanelsMock.mockResolvedValue([panelB]);
    await tick();
    expect(Object.keys(store.getState().panels.pendingPanelUpdates).sort()).toEqual(["B", "Y"]);
  });

  it("D3: a staged edit of an id that was not in the loaded items is kept", async () => {
    const { store } = mount();
    stage(store, ["A", "B", "Z"]);
    batchMock.mockRejectedValueOnce(notFound());
    fetchPanelsMock.mockResolvedValue([panelB]);
    await tick();
    expect(Object.keys(store.getState().panels.pendingPanelUpdates).sort()).toEqual(["B", "Z"]);
  });
});
