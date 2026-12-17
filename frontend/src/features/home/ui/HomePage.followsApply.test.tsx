import { act, screen, waitFor } from "@testing-library/react";

import { notifyEditsApplied } from "../../patchSets/state/editsApplied";
import { dashboard, iso, pipeline, run, summary } from "../test/homeFixtures";
import { renderHome } from "../test/renderHome";
import { HomePage } from "./HomePage";

// HEL-2043 (evaluation-8 CR4): an open Home follows an apply or an Undo (the shared refreshListsForEdits notifies once), reads the
// summary and the shelf's panels again without a loading state, and an unmounted Home causes no request.
jest.mock("../services/homeService");
import { fetchHomeSummary } from "../services/homeService";
jest.mock("../../panels/services/panelService");
import { fetchPanels } from "../../panels/services/panelService";
jest.mock("../../dashboards/tabs/dashboardChangesService");
import { fetchDashboardChanges } from "../../dashboards/tabs/dashboardChangesService";
jest.mock("../hooks/useCoarsePointer");
import { useCoarsePointer } from "../hooks/useCoarsePointer";
jest.mock("../../../app/shell/useIsPhoneShell");
import { useIsPhoneShell } from "../../../app/shell/useIsPhoneShell";

const fetchMock = fetchHomeSummary as jest.MockedFunction<typeof fetchHomeSummary>;
const panelsMock = fetchPanels as jest.MockedFunction<typeof fetchPanels>;
const withPipeline = (name: string) =>
  summary({
    pipelines: [
      pipeline({ pipelineId: "p1", name, runs: [run({ runId: "a", startedAt: iso(-3) })] }),
    ],
    pipelinesWithActivity: 1,
  });
const boards = [
  dashboard("d1", "Markets", "2026-10-13T00:00:00Z", [{ panelId: "x", x: 0, y: 0, w: 6, h: 4 }]),
];

beforeEach(() => {
  fetchMock.mockReset();
  panelsMock.mockReset().mockResolvedValue([]);
  (fetchDashboardChanges as jest.MockedFunction<typeof fetchDashboardChanges>).mockResolvedValue({
    serverNow: "2026-10-13T09:12:00Z",
    items: [],
  });
  (useCoarsePointer as jest.Mock).mockReturnValue(false);
  (useIsPhoneShell as jest.Mock).mockReturnValue(false);
});

it("reads the summary and the shelf's panels again after an apply, keeping what is shown meanwhile", async () => {
  fetchMock.mockResolvedValueOnce(withPipeline("orders-sync"));
  renderHome(<HomePage />, { dashboards: boards });
  expect((await screen.findAllByText("orders-sync")).length).toBeGreaterThan(0);
  await waitFor(() => expect(panelsMock).toHaveBeenCalledTimes(1));
  fetchMock.mockResolvedValueOnce(withPipeline("orders-renamed"));
  act(() => notifyEditsApplied());
  // No loading state: the old name stays until the new answer lands.
  expect(screen.getAllByText("orders-sync").length).toBeGreaterThan(0);
  expect((await screen.findAllByText("orders-renamed")).length).toBeGreaterThan(0);
  expect(screen.queryByText("orders-sync")).not.toBeInTheDocument();
  await waitFor(() => expect(panelsMock).toHaveBeenCalledTimes(2));
  expect(fetchMock).toHaveBeenCalledTimes(2);
});

it("an unmounted Home makes no request when an apply lands", async () => {
  fetchMock.mockResolvedValue(withPipeline("orders-sync"));
  const { unmount } = renderHome(<HomePage />, { dashboards: boards });
  await screen.findAllByText("orders-sync");
  unmount();
  fetchMock.mockClear();
  panelsMock.mockClear();
  act(() => notifyEditsApplied());
  await new Promise((resolve) => setTimeout(resolve, 20));
  expect(fetchMock).not.toHaveBeenCalled();
  expect(panelsMock).not.toHaveBeenCalled();
});

it("an apply that lands during the first load ends on the new data, with no stuck loading state", async () => {
  let releaseFirst: (v: ReturnType<typeof withPipeline>) => void = () => undefined;
  fetchMock.mockReturnValueOnce(new Promise((resolve) => (releaseFirst = resolve)));
  fetchMock.mockResolvedValueOnce(withPipeline("orders-renamed"));
  renderHome(<HomePage />, { dashboards: boards });
  await waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(1));
  act(() => notifyEditsApplied());
  await act(async () => {
    releaseFirst(withPipeline("orders-sync"));
    await Promise.resolve();
  });
  expect((await screen.findAllByText("orders-renamed")).length).toBeGreaterThan(0);
  await waitFor(() => expect(panelsMock).toHaveBeenCalled());
  expect(screen.queryByText("orders-sync")).not.toBeInTheDocument();
});
