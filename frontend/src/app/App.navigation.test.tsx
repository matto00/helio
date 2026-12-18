import { fireEvent, screen, waitFor, within } from "@testing-library/react";
import {
  getConversation as getConversationRequest,
  listConversations as listConversationsRequest,
} from "../features/assistant/services/assistantConversationsService";
import { getPipelines as getPipelinesRequest } from "../features/pipelines/services/pipelineService";
import { fetchSources as fetchSourcesRequest } from "../features/sources/services/dataSourceService";
import {
  fetchDashboards as fetchDashboardsRequest,
  updateDashboardAppearance as updateDashboardAppearanceRequest,
  updateDashboardLayout as updateDashboardLayoutRequest,
} from "../features/dashboards/services/dashboardService";
import {
  fetchPanels as fetchPanelsRequest,
  updatePanelAppearance as updatePanelAppearanceRequest,
} from "../features/panels/services/panelService";
import { renderApp } from "./test/AppFixtures";

// HEL-1600 -- stand in for GET /api/outputs, /api/pipelines/:id/outputs and /api/outputs/:id/{,rows,panels,
// assertion-status,filter-capabilities}, which these tests reach (a bound panel, the OutputPicker) but do not
// exercise (the network guard fails an unmocked request); each rejects (a plain Error) in place of the AxiosError
// network failure.
jest.mock("../features/pipelines/services/outputService", () =>
  require("./test/AppMockFactories").outputServiceMock(),
);

// HEL-1600 -- stands in for GET /api/connectors, which these tests reach (AddSourceModal) but do not exercise.
jest.mock("../features/connectors/services/connectorEntityService", () =>
  require("./test/AppMockFactories").connectorEntityServiceMock(),
);

// HEL-1600 -- stands in for GET /api/connector-brands, which these tests reach (AddSourceModal) but do not exercise.
jest.mock("../features/sources/services/connectorService", () =>
  require("./test/AppMockFactories").connectorServiceMock(),
);

jest.mock("../features/folders/services/resourceFolderService", () =>
  require("./test/AppMockFactories").resourceFolderServiceMock(),
);
jest.mock("../features/dashboards/services/dashboardFolderService", () =>
  require("./test/AppMockFactories").dashboardFolderServiceMock(),
);

jest.mock("../features/pipelines/services/pipelineScheduleListService", () =>
  require("./test/AppMockFactories").pipelineScheduleListServiceMock(),
);

jest.mock("../features/dashboards/services/dashboardService", () =>
  require("./test/AppMockFactories").dashboardServiceMock(),
);

jest.mock("../features/panels/services/panelService", () =>
  require("./test/AppMockFactories").panelServiceMock(),
);

jest.mock("../features/sources/services/dataSourceService", () =>
  require("./test/AppMockFactories").dataSourceServiceMock(),
);

jest.mock("../features/pipelines/services/pipelineService", () =>
  require("./test/AppMockFactories").pipelineServiceMock(),
);

jest.mock("../features/assistant/services/assistantConversationsService", () =>
  require("./test/AppMockFactories").assistantConversationsServiceMock(),
);

jest.mock("../features/auth/services/authService", () =>
  require("./test/AppMockFactories").authServiceMock(),
);

const fetchDashboardsMock = jest.mocked(fetchDashboardsRequest);
const fetchPanelsMock = jest.mocked(fetchPanelsRequest);
const getPipelinesMock = jest.mocked(getPipelinesRequest);
const fetchSourcesMock = jest.mocked(fetchSourcesRequest);
const updateDashboardAppearanceMock = jest.mocked(updateDashboardAppearanceRequest);
const updateDashboardLayoutMock = jest.mocked(updateDashboardLayoutRequest);
const updatePanelAppearanceMock = jest.mocked(updatePanelAppearanceRequest);
const listConversationsMock = jest.mocked(listConversationsRequest);
const getConversationMock = jest.mocked(getConversationRequest);

describe("App", () => {
  beforeEach(() => {
    window.localStorage.clear();
    document.documentElement.removeAttribute("data-theme");
    fetchDashboardsMock.mockReset();
    fetchPanelsMock.mockReset();
    updateDashboardAppearanceMock.mockReset();
    updateDashboardLayoutMock.mockReset();
    updatePanelAppearanceMock.mockReset();
    listConversationsMock.mockReset();
    listConversationsMock.mockResolvedValue([]);
    getConversationMock.mockReset();
    fetchSourcesMock.mockReset();
    fetchSourcesMock.mockResolvedValue([]);
    HTMLDialogElement.prototype.showModal = jest.fn(function () {
      this.setAttribute("open", "");
    });
    HTMLDialogElement.prototype.close = jest.fn(function () {
      this.removeAttribute("open");
    });
  });

  it("renders the Data Pipelines nav link and navigates to /pipelines", async () => {
    fetchDashboardsMock.mockResolvedValue([]);
    fetchPanelsMock.mockResolvedValue([]);

    renderApp();

    // Scoped to the desktop sidebar landmark: BottomNav (hidden >=768px via
    // CSS, which jsdom doesn't evaluate) also renders a "Data Pipelines"
    // link, so an unscoped query would be ambiguous.
    const sidebarNav = await screen.findByRole("navigation", { name: "Main navigation" });
    const pipelinesLink = within(sidebarNav).getByRole("link", { name: "Data Pipelines" });
    expect(pipelinesLink).toBeInTheDocument();
    expect(pipelinesLink).toHaveAttribute("href", "/pipelines");

    fireEvent.click(pipelinesLink);

    // HEL-554: with zero dashboards, the onboarding checklist's own
    // fetch-trigger effect (visible on "/") already warms the pipelines
    // fetch before this click, so by the time `/pipelines` mounts, both the
    // sidebar's own empty-state "+"/CTA AND the main page's empty-state CTA
    // can legitimately coexist — scope to the main content landmark (the
    // same disambiguation this test already applies to the sidebar nav
    // link above) so the query isn't ambiguous across all three.
    const main = screen.getByRole("main");
    await waitFor(() =>
      expect(within(main).getByRole("button", { name: "New pipeline" })).toBeInTheDocument(),
    );
  });

  it("renders the Data Sources nav link pointing to /sources in the sidebar", async () => {
    fetchDashboardsMock.mockResolvedValue([]);
    fetchPanelsMock.mockResolvedValue([]);

    renderApp();

    const sidebarNav = await screen.findByRole("navigation", { name: "Main navigation" });
    const dataSourcesLink = within(sidebarNav).getByRole("link", { name: "Data Sources" });
    expect(dataSourcesLink).toBeInTheDocument();
    expect(dataSourcesLink).toHaveAttribute("href", "/sources");
  });

  it("shows 'Data Pipelines' breadcrumb when route is /pipelines", async () => {
    fetchDashboardsMock.mockResolvedValue([]);
    fetchPanelsMock.mockResolvedValue([]);

    renderApp({ initialPath: "/pipelines" });

    await waitFor(() =>
      expect(screen.getByRole("navigation", { name: "Breadcrumb" })).toHaveTextContent(
        "Data Pipelines",
      ),
    );
  });

  // HEL-664 (tasks.md 4.1/4.2/4.2a) — the /chat nav entry, route, and
  // breadcrumb, mirroring the Metrics tests immediately above. F-009/F-085:
  // the nav label/breadcrumb are "Assistant" now (the interaction surfaces
  // this destination opens onto already said "Assistant"); the route path
  // (/chat) is unchanged.
  it("renders an Assistant nav link pointing to /chat in the sidebar", async () => {
    fetchDashboardsMock.mockResolvedValue([]);
    fetchPanelsMock.mockResolvedValue([]);

    renderApp();

    const sidebarNav = await screen.findByRole("navigation", { name: "Main navigation" });
    const chatLink = within(sidebarNav).getByRole("link", { name: "Assistant" });
    expect(chatLink).toBeInTheDocument();
    expect(chatLink).toHaveAttribute("href", "/chat");
  });

  it("navigates to /chat and renders ChatPage", async () => {
    fetchDashboardsMock.mockResolvedValue([]);
    fetchPanelsMock.mockResolvedValue([]);

    renderApp();

    await waitFor(() => expect(fetchDashboardsMock).toHaveBeenCalledTimes(1));

    const sidebarNav = screen.getByRole("navigation", { name: "Main navigation" });
    fireEvent.click(within(sidebarNav).getByRole("link", { name: "Assistant" }));

    await waitFor(() => expect(document.querySelector(".chat-page")).toBeInTheDocument());
  });

  it("shows 'Assistant' breadcrumb when route is /chat", async () => {
    fetchDashboardsMock.mockResolvedValue([]);
    fetchPanelsMock.mockResolvedValue([]);

    renderApp({ initialPath: "/chat" });

    await waitFor(() =>
      expect(screen.getByRole("navigation", { name: "Breadcrumb" })).toHaveTextContent("Assistant"),
    );
  });

  // skeptic-final-1.md change request 1 — `breadcrumbItemName` (App.tsx) had
  // no "chat" arm, so the breadcrumb (and the mobile pill's "current:" label)
  // never reflected the selected conversation's title, unlike every sibling
  // Redux-selection section (e.g. pipelines). Mirrors the /pipelines
  // breadcrumb-reflects-selection test above, for both the fallback-to-first
  // case and an explicit desktop-sidebar selection.
  it("shows the fallback-selected (first) conversation's title in the breadcrumb when nothing is explicitly selected", async () => {
    fetchDashboardsMock.mockResolvedValue([]);
    fetchPanelsMock.mockResolvedValue([]);
    listConversationsMock.mockResolvedValue([
      {
        id: "conv-1",
        title: "Netflix dashboard build",
        pinned: false,
        updatedAt: "2026-08-01T00:00:00Z",
      },
      {
        id: "conv-2",
        title: "Revenue pipeline debug",
        pinned: false,
        updatedAt: "2026-08-02T00:00:00Z",
      },
    ]);

    renderApp({ initialPath: "/chat" });

    await waitFor(() =>
      expect(screen.getByRole("navigation", { name: "Breadcrumb" })).toHaveTextContent(
        "Netflix dashboard build",
      ),
    );
  });

  it("updates the breadcrumb to the selected conversation's title after selecting from the desktop sidebar", async () => {
    fetchDashboardsMock.mockResolvedValue([]);
    fetchPanelsMock.mockResolvedValue([]);
    listConversationsMock.mockResolvedValue([
      {
        id: "conv-1",
        title: "Netflix dashboard build",
        pinned: false,
        updatedAt: "2026-08-01T00:00:00Z",
      },
      {
        id: "conv-2",
        title: "Revenue pipeline debug",
        pinned: false,
        updatedAt: "2026-08-02T00:00:00Z",
      },
    ]);

    renderApp({ initialPath: "/chat" });

    await waitFor(() =>
      expect(screen.getByRole("navigation", { name: "Breadcrumb" })).toHaveTextContent(
        "Netflix dashboard build",
      ),
    );

    // The phone sheet is closed here, so this is unambiguously the desktop
    // sidebar's own conversation row button.
    fireEvent.click(await screen.findByRole("button", { name: "Revenue pipeline debug" }));

    await waitFor(() =>
      expect(screen.getByRole("navigation", { name: "Breadcrumb" })).toHaveTextContent(
        "Revenue pipeline debug",
      ),
    );
  });

  // Task 5.1 — the phone section-item sheet reuses MobileNavSheet for
  // /sources, /pipelines, not just dashboards. These two tests
  // exercise the /pipelines wiring specifically: `toHref`-style navigation
  // (not a Redux select) and the empty-state message, per
  // notes/mobile-pwa-handoff.md §W3.3 ("every section is a picker, never a
  // dead end"). jsdom doesn't evaluate the `<768px` CSS gate, so the
  // phone title control is queryable regardless of viewport.
  it("phone section sheet on /pipelines navigates to the tapped pipeline's detail route", async () => {
    fetchDashboardsMock.mockResolvedValue([]);
    fetchPanelsMock.mockResolvedValue([]);
    // `mockResolvedValue` (not `...Once`) — both `SidebarBody` (gated on
    // `status === "idle"`) and `PipelinesPage` (unconditional) independently
    // dispatch `fetchPipelines()` on mount, so `getPipelines()` is called
    // twice; whichever call resolves last wins in the reducer, so both need
    // the same data or the test is order-dependent/flaky.
    getPipelinesMock.mockResolvedValue([
      {
        id: "pipe-1",
        accessRole: "owner",
        name: "Revenue ETL",
        roots: [{ id: "root-1", dataSourceId: "src-1", dataSourceName: "Profit" }],
        lastRunStatus: "succeeded",
        lastRunAt: "2026-03-14T10:00:00Z",
        lastRunRowCount: 10,
      },
    ]);

    renderApp({ initialPath: "/pipelines" });

    const titleButton = await screen.findByRole("button", { name: /Switch data pipelines/i });
    fireEvent.click(titleButton);

    // Exact name (not a substring regex): the desktop sidebar's
    // `ActionsMenu` trigger for the same pipeline is aria-labelled
    // "Revenue ETL actions", which a loose `/Revenue ETL/` match would also
    // catch since jsdom doesn't hide it via the `<768px` CSS gate.
    const sheetItem = await screen.findByRole("button", { name: "Revenue ETL" });
    fireEvent.click(sheetItem);

    // Selecting navigates (not a Redux select), and dismisses the sheet.
    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
    // HEL-1579 (owner ruling `header-owns-name`): on the rail shell the pipeline detail page's own header
    // carries the name, so the command-bar breadcrumb no longer repeats it. The route change is asserted
    // through the shell's sr-only <h1> ("Data Pipelines: <name>"), which reads the same active item.
    await waitFor(() =>
      expect(screen.getByRole("heading", { level: 1 })).toHaveTextContent(
        "Data Pipelines: Revenue ETL",
      ),
    );
    expect(screen.getByRole("navigation", { name: "Breadcrumb" })).not.toHaveTextContent(
      "Revenue ETL",
    );
  });

  // HEL-773 task 5.7 — the bare-`<p>` `emptyMessage` string this test used to
  // assert on is retired; pipelines is a section WITH a create action, so
  // its empty branch now renders the shared `EmptyState` primitive carrying
  // that action's CTA (AC8/AC9), not message-only.
  it("phone section sheet on /pipelines shows the shared EmptyState with its create-pipeline CTA when there are no pipelines", async () => {
    fetchDashboardsMock.mockResolvedValue([]);
    fetchPanelsMock.mockResolvedValue([]);
    getPipelinesMock.mockResolvedValue([]);

    renderApp({ initialPath: "/pipelines" });

    const titleButton = await screen.findByRole("button", { name: /Switch data pipelines/i });
    fireEvent.click(titleButton);

    const dialog = await screen.findByRole("dialog");
    expect(within(dialog).getByText("Build your first pipeline")).toBeInTheDocument();
    expect(within(dialog).getByRole("button", { name: "New pipeline" })).toBeInTheDocument();
  });

  // HEL-724 — `usePickerSelection` is the single implementation driving both
  // the breadcrumb item name and the phone sheet's selection for this section
  // (design.md tasks 1.3/3.3 — the two used to be independent switches in
  // App.tsx that could silently drift). Sources has since moved from Redux
  // selection to NAVIGATION, like pipelines: `/sources` is a section
  // overview and `/sources/:id` the detail.
  it("names no source in the breadcrumb on the section overview, where none is selected", async () => {
    fetchDashboardsMock.mockResolvedValue([]);
    fetchPanelsMock.mockResolvedValue([]);
    fetchSourcesMock.mockResolvedValue([
      {
        id: "src-1",
        name: "Profit CSV",
        type: "dataset",
        createdAt: "2026-01-01T00:00:00Z",
        updatedAt: "2026-01-01T00:00:00Z",
        inferredSchema: [],
      },
      {
        id: "src-2",
        name: "Ops SQL",
        type: "dataset",
        createdAt: "2026-01-02T00:00:00Z",
        updatedAt: "2026-01-02T00:00:00Z",
        inferredSchema: [],
      },
    ]);

    renderApp({ initialPath: "/sources" });

    // The breadcrumb resolves to the section alone. It used to name
    // `items[0]` ("Profit CSV") via a `selectedSourceId ?? items[0]` fallback,
    // which claimed a source was open when none was — the same arbitrary
    // fallback that made a bare `/sources` render one source's detail.
    await waitFor(() =>
      expect(screen.getByRole("navigation", { name: "Breadcrumb" })).toHaveTextContent(
        "Data Sources",
      ),
    );
    expect(screen.getByRole("navigation", { name: "Breadcrumb" })).not.toHaveTextContent(
      "Profit CSV",
    );
  });
});
