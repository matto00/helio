import { screen } from "@testing-library/react";
import * as publicDashboardService from "../services/publicDashboardService";
import { makeMarkdownPanel } from "../../../test/panelFixtures";
import { publicPanelsResult } from "../../../test/publicPanelsResult";
import {
  mockWidthListeners,
  item,
  imagePanel,
  renderViewer,
} from "../test/PublicDashboardViewerPageLayoutFixtures";

// HEL-2104: the share viewer renders image and markdown panels through the shared components, so an upload URL must
// target the API origin there too (the SPA and the API are different origins in prod).
jest.mock("../../../config/env", () => ({
  ...jest.requireActual("../../../config/env"),
  API_BASE_URL: "https://api.example.test",
}));

jest.mock("react-grid-layout", () => {
  const React = require("react") as typeof import("react");
  return {
    ...jest.requireActual("react-grid-layout"),
    useContainerWidth: () => {
      const [width, setWidth] = React.useState(1408);
      React.useEffect(() => {
        const listener = (w: number) => setWidth(w);
        mockWidthListeners.add(listener);
        return () => {
          mockWidthListeners.delete(listener);
        };
      }, []);
      return {
        width,
        mounted: true,
        containerRef: { current: null },
        measureWidth: () => undefined,
      };
    },
  };
});

jest.mock("../services/publicDashboardService", () =>
  require("../test/PublicDashboardViewerPageLayoutMockFactories").publicDashboardServiceMock(),
);

jest.mock("../../panels/services/panelService", () =>
  require("../test/PublicDashboardViewerPageLayoutMockFactories").panelServiceMock(),
);

const ID = "3f2b8c1e-5a47-4d1e-9c0a-7b6e2d1f4a90";
const API_URL = `https://api.example.test/api/uploads/image/${ID}`;

describe("public share viewer upload URLs (HEL-2104)", () => {
  it("renders an image panel's upload path and a markdown upload ref from the API origin", async () => {
    const img = {
      ...imagePanel,
      config: { imageUrl: `/api/uploads/image/${ID}`, imageFit: "cover", caption: null },
    };
    const md = makeMarkdownPanel({
      id: "md",
      dashboardId: "dash-1",
      title: "Story",
      config: { content: `![logo](helio://uploads/image/${ID})` },
    });
    jest.mocked(publicDashboardService.fetchPublicDashboardPanels).mockResolvedValue(
      publicPanelsResult([md, img], {
        lg: [],
        md: [item("md", 0, 0, 5, 4), item("img", 5, 0, 5, 5)],
        sm: [],
        xs: [],
      }),
    );
    const { container } = renderViewer();
    expect((await screen.findByTestId("markdown-content")).textContent).toContain(
      `![logo](${API_URL})`,
    );
    expect(container.querySelector("img")?.getAttribute("src")).toBe(API_URL);
  });
});
