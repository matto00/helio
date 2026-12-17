import { act } from "@testing-library/react";

import { fetchDashboardPanelStatus } from "../services/panelStatusService";
import { refreshHeldOutputs } from "./outputFreshness";
import {
  getPanelStatusSnapshot,
  resetPanelStatusStoreForTests,
  subscribePanelStatus,
} from "./panelStatusStore";

// HEL-2043 (cycle 9): the data-invalid badge and the freshness line come from a polled snapshot (every 15 s). An apply that repairs an
// Output must not wait for the next tick: a mounted dashboard reads its status at once, and nothing reads when nobody listens.
jest.mock("../services/panelStatusService");
const fetchMock = jest.mocked(fetchDashboardPanelStatus);
const snap = (invalid: boolean) => ({
  items: [
    {
      panelId: "p1",
      lastRunAt: null,
      runStatus: null,
      dataUpdatedAt: null,
      invalid,
    },
  ],
  sources: [],
});
const flush = () =>
  act(async () => {
    await Promise.resolve();
    await Promise.resolve();
  });

beforeEach(() => {
  jest.useFakeTimers();
  resetPanelStatusStoreForTests();
  fetchMock.mockReset();
});
afterEach(() => jest.useRealTimers());

it("a repaired Output clears the invalid badge without waiting for the poll", async () => {
  fetchMock.mockResolvedValueOnce(snap(true));
  const off = subscribePanelStatus("d1", jest.fn());
  await flush();
  expect(getPanelStatusSnapshot("d1")?.items[0].invalid).toBe(true);
  fetchMock.mockResolvedValueOnce(snap(false));
  refreshHeldOutputs();
  await flush();
  expect(fetchMock).toHaveBeenCalledTimes(2);
  expect(getPanelStatusSnapshot("d1")?.items[0].invalid).toBe(false);
  off();
});

it("makes no request when no dashboard is listening", async () => {
  refreshHeldOutputs();
  await flush();
  expect(fetchMock).not.toHaveBeenCalled();
});
