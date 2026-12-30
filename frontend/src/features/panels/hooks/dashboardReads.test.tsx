import { act, renderHook } from "@testing-library/react";
import type { PropsWithChildren } from "react";

import { makeOutputPanel } from "../../../test/panelFixtures";
import { fetchOutputHistory } from "../history/outputHistoryService";
import { resetHistoryCache } from "../history/outputHistoryCache";
import { useOutputHistory } from "../history/useOutputHistory";
import { subscribeToPipelineSucceeded } from "../services/pipelineRunFanout";
import { fetchOutputMeta } from "../state/outputMetaCache";
import { useStoryRoles } from "../ui/grid/story/StoryLayout";
import { DashboardReadsContext } from "./dashboardReads";
import { useOutputMeta } from "./useOutputMeta";
import { usePanelRunRefresh } from "./usePanelRunRefresh";

// HEL-2276 D10: each reader a dashboard card uses asks to join when it is inside the dashboard, and only there.

jest.mock("../services/pipelineRunFanout", () => ({
  subscribeToPipelineSucceeded: jest.fn(() => () => undefined),
  subscribeToPipelineTerminal: jest.fn(() => () => undefined),
}));
jest.mock("../state/outputMetaCache", () => ({
  ...jest.requireActual("../state/outputMetaCache"),
  fetchOutputMeta: jest.fn(() => new Promise(() => undefined)),
  getOutputMetaCached: jest.fn(() => undefined),
}));
jest.mock("../history/outputHistoryService", () => ({
  fetchOutputHistory: jest.fn(() => new Promise(() => undefined)),
  fetchPublicOutputHistory: jest.fn(),
}));
jest.mock("./useOutputMeta", () => ({
  useOutputMeta: jest.fn(() => ({ output: { pipelineId: "p" }, isLoading: false })),
}));

const onDashboard = ({ children }: PropsWithChildren) => (
  <DashboardReadsContext.Provider value={true}>{children}</DashboardReadsContext.Provider>
);
const meta = jest.mocked(fetchOutputMeta);
const history = jest.mocked(fetchOutputHistory);

beforeEach(() => {
  jest.clearAllMocks();
  resetHistoryCache();
});

it("the metadata re-read after a run", () => {
  renderHook(() => usePanelRunRefresh("o", jest.fn()), { wrapper: onDashboard });
  act(() => jest.mocked(subscribeToPipelineSucceeded).mock.calls[0][1]());
  expect(meta).toHaveBeenCalledWith("o", { join: true });
  expect(useOutputMeta).toHaveBeenCalledWith("o");
});

it("a story's roles", () => {
  const members = [makeOutputPanel({ id: "p", dashboardId: "d", config: { outputId: "o" } })];
  renderHook(() => useStoryRoles(members), { wrapper: onDashboard });
  expect(meta).toHaveBeenCalledWith("o", { join: true });
});

it("a card's history, and not the same hook on another page", () => {
  const useRead = () => useOutputHistory("o", "panel", undefined, undefined, true, null);
  renderHook(useRead, { wrapper: onDashboard });
  expect(history.mock.calls).toEqual([["o", { join: true }]]);
  history.mockClear();
  resetHistoryCache();
  renderHook(useRead);
  expect(history.mock.calls).toEqual([["o"]]);
});
