import { act, screen } from "@testing-library/react";

import * as publicDashboardService from "../services/publicDashboardService";
import { makeOutputPanel } from "../../../test/panelFixtures";
import { publicPanelsResult } from "../../../test/publicPanelsResult";
import type { Panel } from "../../panels/types/panel";
import type { DashboardLayout } from "../types/dashboard";
import {
  item,
  mockWidthListeners,
  renderViewer,
} from "../test/PublicDashboardViewerPageLayoutFixtures";

// HEL-1863: a share-link viewer sees a generic "unavailable" panel for an Output panel listed `outputAccess: "removed"`,
// in the grid and in the phone stack, and no per-panel data request is made for it.
let mockContainerWidth = 1408;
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
        setState({ width: mockContainerWidth, mounted: true });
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

const removed = {
  ...makeOutputPanel({
    id: "gone",
    dashboardId: "dash-1",
    title: "Revenue",
    config: { outputId: "o1" },
  }),
  outputAccess: "removed",
} as Panel;
const layout: DashboardLayout = {
  lg: [item("gone", 0, 0, 6, 6)],
  md: [item("gone", 0, 0, 5, 6)],
  sm: [item("gone", 0, 0, 3, 6)],
  xs: [item("gone", 0, 0, 2, 6)],
};

function expectNoDataRequests() {
  expect(publicDashboardService.fetchPublicPanelRows).not.toHaveBeenCalled();
  expect(publicDashboardService.fetchPublicOutputMeta).not.toHaveBeenCalled();
  expect(publicDashboardService.fetchPublicDistinctValues).not.toHaveBeenCalled();
}

describe("PublicDashboardViewerPage with a removed Output panel", () => {
  beforeEach(() => {
    jest.clearAllMocks();
    fetchPanelsMock.mockResolvedValue(publicPanelsResult([removed], layout));
  });

  it("shows the generic unavailable state in the grid and never names access or people", async () => {
    mockContainerWidth = 1408;
    renderViewer();
    // C9 (owner ruling): the title only; no body line.
    const title = await screen.findByText("Unavailable");
    expect(screen.queryByText("This panel is unavailable.")).not.toBeInTheDocument();
    // Centred like a live empty panel: inside the card body, in the flex:1 `panel-content--state` body.
    expect(title.closest(".panel-content--state")?.parentElement).toHaveClass(
      "public-dashboard-viewer__card-body",
    );
    expect(screen.queryByText(/access/i)).not.toBeInTheDocument();
    // A neutral glyph: the lock hints at permissions, which this state must not.
    expect(document.querySelector(".lucide-lock")).not.toBeInTheDocument();
    expect(screen.getByTestId("unavailable-icon")).toBeInTheDocument();
    expectNoDataRequests();
  });

  it("shows it in the phone stack too", async () => {
    mockContainerWidth = 390;
    renderViewer();
    const title = await screen.findByText("Unavailable");
    expect(screen.queryByText("This panel is unavailable.")).not.toBeInTheDocument();
    // The stack item keeps its natural height: no centring body around the state.
    expect(title.closest(".panel-content")).toBeNull();
    await act(async () => undefined);
    expectNoDataRequests();
  });
});
