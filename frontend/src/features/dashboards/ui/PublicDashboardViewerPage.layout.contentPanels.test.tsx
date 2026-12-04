import { screen, waitFor } from "@testing-library/react";
import * as publicDashboardService from "../services/publicDashboardService";
import * as panelService from "../../panels/services/panelService";
import {
  makeDividerPanel,
  makeFormPanel,
  makeImagePanel,
  makeMarkdownPanel,
  makeTextPanel,
} from "../../../test/panelFixtures";
import { publicPanelsResult } from "../../../test/publicPanelsResult";
import {
  mockWidthListeners,
  item,
  markdownPanel,
  imagePanel,
  renderViewer,
} from "../test/PublicDashboardViewerPageLayoutFixtures";

let mockContainerWidth = 1408;
// The REAL `useContainerWidth` contract (react-grid-layout 2.2.4): it starts at `initialWidth` 1280 and measures in a
// passive effect after the first commit; with `measureBeforeMount: true`, `mounted` stays false until that measurement.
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

// A form panel must never reach the signed-in FormRenderer (submit path + authenticated schema route).
jest.mock("../../panels/ui/renderers/FormRenderer", () =>
  require("../test/PublicDashboardViewerPageLayoutMockFactories").FormRendererMock(),
);

jest.mock("../../panels/services/panelService", () =>
  require("../test/PublicDashboardViewerPageLayoutMockFactories").panelServiceMock(),
);

const fetchPanelsMock = jest.mocked(publicDashboardService.fetchPublicDashboardPanels);
const fetchRowsMock = jest.mocked(publicDashboardService.fetchPublicPanelRows);
const fetchMetaMock = jest.mocked(publicDashboardService.fetchPublicOutputMeta);
const fetchFormSchemaMock = jest.mocked(publicDashboardService.fetchPublicFormSchema);
const submitFormPanelMock = jest.mocked(panelService.submitFormPanel);

beforeEach(() => {
  mockContainerWidth = 1408;
  fetchPanelsMock.mockReset();
  fetchRowsMock.mockReset().mockResolvedValue({
    items: [{ region: "east" }],
    total: 1,
    offset: 0,
    limit: 200,
  });
  fetchMetaMock.mockReset().mockResolvedValue({
    kind: "table",
    config: {},
    schema: [{ name: "region", type: "string" }],
    ownerId: null,
  });
  fetchFormSchemaMock.mockReset();
  submitFormPanelMock.mockReset();
});

describe("PublicDashboardViewerPage content panels (HEL-1587)", () => {
  it("renders markdown, image (with caption), text and divider through the shared renderers", async () => {
    fetchPanelsMock.mockResolvedValue(
      publicPanelsResult(
        [
          markdownPanel,
          imagePanel,
          makeTextPanel({ id: "txt", title: "Note", config: { content: "Plain note body" } }),
          makeDividerPanel({ id: "div", title: "Rule" }),
        ],
        {
          lg: [],
          md: [
            item("md", 0, 0, 5, 4),
            item("img", 5, 0, 5, 5),
            item("txt", 0, 4, 5, 3),
            item("div", 0, 7, 10, 2),
          ],
          sm: [],
          xs: [],
        },
      ),
    );
    const { container } = renderViewer();
    // The jest `react-markdown` stand-in renders the raw source under this test id (the real renderer is covered by the e2e).
    expect(await screen.findByTestId("markdown-content")).toHaveTextContent(
      "Headline of the story",
    );
    expect(screen.queryByText("markdown")).not.toBeInTheDocument();
    const img = container.querySelector("img");
    expect(img?.getAttribute("src")).toBe("/api/uploads/image/abc");
    expect(screen.getByText("A caption")).toBeInTheDocument();
    expect(screen.getByText("Plain note body")).toBeInTheDocument();
    expect(container.querySelector(".divider-panel, [role='separator']")).not.toBeNull();
  });

  // GUARD, not a red: jest maps `react-markdown` to a stand-in that prints the raw source, so the markdown half of this proves
  // nothing about sanitising (the e2e, on the real renderer, is the check); the hostile image URL half runs the real code.
  it("renders hostile markdown and a hostile image URL inert", async () => {
    const hostileMd = makeMarkdownPanel({
      id: "md",
      title: "Story",
      config: {
        content:
          'Safe line\n\n<script>window.__pwned = 1</script>\n\n[click](javascript:window.__pwned=2)\n\n<img src=x onerror="window.__pwned=3">\n\n![p](javascript:window.__pwned=4)',
      },
    });
    const hostileImg = makeImagePanel({
      id: "img",
      title: "Photo",
      config: { imageUrl: "javascript:alert(1)", imageFit: "cover", caption: null },
    });
    const dataImg = makeImagePanel({
      id: "img2",
      title: "Data",
      config: {
        imageUrl: "data:text/html,<script>alert(1)</script>",
        imageFit: "cover",
        caption: null,
      },
    });
    fetchPanelsMock.mockResolvedValue(
      publicPanelsResult([hostileMd, hostileImg, dataImg], {
        lg: [],
        md: [item("md", 0, 0, 5, 5), item("img", 5, 0, 5, 5), item("img2", 0, 5, 5, 5)],
        sm: [],
        xs: [],
      }),
    );
    const { container } = renderViewer();
    await screen.findByTestId("markdown-content");
    expect(container.querySelector("script")).toBeNull();
    expect(container.querySelector("a[href^='javascript']")).toBeNull();
    expect(container.querySelector("[src^='javascript']")).toBeNull();
    expect(container.querySelector("[src^='data:']")).toBeNull();
    expect(container.querySelector("[onerror]")).toBeNull();
    expect((window as unknown as { __pwned?: number }).__pwned).toBeUndefined();
    // Both hostile image panels show the existing empty state, never an <img>.
    expect(container.querySelectorAll(".image-panel--empty")).toHaveLength(2);
  });

  it("never renders a form panel through PanelContent / FormRenderer", async () => {
    fetchFormSchemaMock.mockResolvedValue({ fields: [] });
    fetchPanelsMock.mockResolvedValue(
      publicPanelsResult(
        [
          makeFormPanel({
            id: "frm",
            title: "Intake",
            config: {
              dataSourceId: "ds-1",
              fields: [{ sourceField: "qty", control: "number" }],
              submit: { writeMode: "append" },
            },
          }),
        ],
        { lg: [], md: [item("frm", 0, 0, 5, 5)], sm: [], xs: [] },
      ),
    );
    renderViewer();
    // FormRenderer is mocked to throw; reaching here without an error boundary trip means the preview was used.
    await waitFor(() => expect(fetchFormSchemaMock).toHaveBeenCalledWith("dash-1", "frm", "tok"));
  });
});
