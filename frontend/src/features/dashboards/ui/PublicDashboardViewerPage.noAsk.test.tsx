import { act, screen } from "@testing-library/react";

import * as publicDashboardService from "../services/publicDashboardService";
import { makeOutputPanel } from "../../../test/panelFixtures";
import { publicPanelsResult } from "../../../test/publicPanelsResult";
import type { DashboardLayout } from "../types/dashboard";
import {
  item,
  mockWidthListeners,
  renderViewer,
} from "../test/PublicDashboardViewerPageLayoutFixtures";

// HEL-2031 (a GUARD, not a red-first case: the public viewer is mounted outside the authenticated shell and renders
// neither the panel menu nor the detail-modal ask action): a share-link viewer never sees "Ask about this panel".
jest.mock("react-grid-layout", () => {
  const React = require("react") as typeof import("react");
  return {
    ...jest.requireActual("react-grid-layout"),
    useContainerWidth: (options?: { measureBeforeMount?: boolean }) => {
      const [state, setState] = React.useState({
        width: 1280,
        mounted: !options?.measureBeforeMount,
      });
      React.useEffect(() => {
        setState({ width: 1408, mounted: true });
        const listener = (width: number) => setState({ width, mounted: true });
        mockWidthListeners.add(listener);
        return () => {
          mockWidthListeners.delete(listener);
        };
      }, []);
      return { ...state, containerRef: { current: null }, measureWidth: () => undefined };
    },
  };
});

jest.mock("../services/publicDashboardService", () =>
  require("../test/PublicDashboardViewerPageLayoutMockFactories").publicDashboardServiceMock(),
);

const fetchPanelsMock = jest.mocked(publicDashboardService.fetchPublicDashboardPanels);

const live = makeOutputPanel({
  id: "live",
  dashboardId: "dash-1",
  title: "Revenue",
  config: { outputId: "o1" },
});
const layout: DashboardLayout = {
  lg: [item("live", 0, 0, 6, 6)],
  md: [item("live", 0, 0, 5, 6)],
  sm: [item("live", 0, 0, 3, 6)],
  xs: [item("live", 0, 0, 2, 6)],
};

describe("PublicDashboardViewerPage has no ask entry (HEL-2031)", () => {
  it("renders a live Output panel with no 'Ask about this panel' control and no panel actions menu", async () => {
    jest.clearAllMocks();
    fetchPanelsMock.mockResolvedValue(publicPanelsResult([live], layout));
    jest
      .mocked(publicDashboardService.fetchPublicPanelRows)
      .mockResolvedValue({ items: [], total: 0, offset: 0, limit: 200 });
    jest
      .mocked(publicDashboardService.fetchPublicOutputMeta)
      .mockResolvedValue({ kind: "table", config: {}, schema: [], ownerId: null });
    renderViewer();
    await screen.findByText("Revenue");
    await act(async () => undefined);
    expect(screen.queryByText("Ask about this panel")).toBeNull();
    expect(screen.queryByRole("button", { name: /Ask about/ })).toBeNull();
    expect(screen.queryByRole("button", { name: /panel actions/ })).toBeNull();
  });
});
