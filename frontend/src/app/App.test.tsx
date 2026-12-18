import { fireEvent, screen, waitFor, within } from "@testing-library/react";
import {
  getConversation as getConversationRequest,
  listConversations as listConversationsRequest,
} from "../features/assistant/services/assistantConversationsService";
import { getMeRequest } from "../features/auth/services/authService";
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
import {
  defaultDashboardAppearance,
  defaultDashboardLayout,
  defaultPanelAppearance,
  renderApp,
} from "./test/AppFixtures";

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

// HEL-287: App always dispatches rehydrateAuth() on mount (identity is the
// httpOnly cookie now, not a sessionStorage token, so there is nothing to
// gate the call on). getMeRequest is mocked to always succeed by default,
// which keeps `authenticated: true` fixtures authenticated post-rehydrate;
// tests using `authenticated: false` override it to reject for that test
// only (see "redirects unauthenticated user from /pipelines to /login").
const getMeRequestMock = jest.mocked(getMeRequest);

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

  // HEL-1620: StrictMode (dev build) runs App's mount effect twice with the same stale `idle` closure,
  // so the status gate alone issued two identical GET /api/auth/me per full page load.
  it("issues exactly one session rehydrate (GET /api/auth/me) per mount under StrictMode", async () => {
    getMeRequestMock.mockClear();
    fetchDashboardsMock.mockResolvedValue([]);
    getPipelinesMock.mockResolvedValue([]);
    renderApp({ idleAuth: true, strictMode: true, initialPath: "/dashboards" });
    await waitFor(() => expect(getMeRequestMock).toHaveBeenCalled());
    expect(getMeRequestMock).toHaveBeenCalledTimes(1);
  });

  it("auto-selects the most recently updated dashboard and loads its panels", async () => {
    // Backend returns dashboards sorted by lastUpdated desc — most recently updated is first.
    fetchDashboardsMock.mockResolvedValue([
      {
        id: "dashboard-2",
        name: "Executive",
        meta: {
          createdBy: "system",
          createdAt: "2026-03-14T11:00:00Z",
          lastUpdated: "2026-03-14T12:00:00Z",
        },
        appearance: defaultDashboardAppearance,
        layout: defaultDashboardLayout,
      },
      {
        id: "dashboard-1",
        name: "Operations",
        meta: {
          createdBy: "system",
          createdAt: "2026-03-14T10:00:00Z",
          lastUpdated: "2026-03-14T10:00:00Z",
        },
        appearance: defaultDashboardAppearance,
        layout: defaultDashboardLayout,
      },
    ]);
    fetchPanelsMock.mockResolvedValue([]);

    renderApp();

    await waitFor(() => expect(fetchDashboardsMock).toHaveBeenCalledTimes(1));
    await waitFor(() => expect(fetchPanelsMock).toHaveBeenCalledWith("dashboard-2"));
    expect(screen.getByLabelText("Active dashboard")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Executive" })).toHaveAttribute(
      "aria-pressed",
      "true",
    );
  });

  it("loads panels lazily when the user changes the selected dashboard", async () => {
    // Backend returns dashboards sorted by lastUpdated desc — most recently updated is first.
    fetchDashboardsMock.mockResolvedValue([
      {
        id: "dashboard-2",
        name: "Executive",
        meta: {
          createdBy: "system",
          createdAt: "2026-03-14T11:00:00Z",
          lastUpdated: "2026-03-14T12:00:00Z",
        },
        appearance: defaultDashboardAppearance,
        layout: defaultDashboardLayout,
      },
      {
        id: "dashboard-1",
        name: "Operations",
        meta: {
          createdBy: "system",
          createdAt: "2026-03-14T10:00:00Z",
          lastUpdated: "2026-03-14T10:00:00Z",
        },
        appearance: defaultDashboardAppearance,
        layout: defaultDashboardLayout,
      },
    ]);
    fetchPanelsMock.mockResolvedValue([]);

    renderApp();

    await waitFor(() => expect(fetchPanelsMock).toHaveBeenCalledWith("dashboard-2"));

    fireEvent.click(screen.getByRole("button", { name: "Operations" }));

    await waitFor(() => expect(fetchPanelsMock).toHaveBeenCalledWith("dashboard-1"));
    expect(screen.getByRole("button", { name: "Operations" })).toHaveAttribute(
      "aria-pressed",
      "true",
    );
  });

  it("keeps panel content visible when switching dashboards", async () => {
    // Backend returns dashboards sorted by lastUpdated desc — most recently updated is first.
    fetchDashboardsMock.mockResolvedValue([
      {
        id: "dashboard-2",
        name: "Executive",
        meta: {
          createdBy: "system",
          createdAt: "2026-03-14T11:00:00Z",
          lastUpdated: "2026-03-14T12:00:00Z",
        },
        appearance: defaultDashboardAppearance,
        layout: defaultDashboardLayout,
      },
      {
        id: "dashboard-1",
        name: "Operations",
        meta: {
          createdBy: "system",
          createdAt: "2026-03-14T10:00:00Z",
          lastUpdated: "2026-03-14T10:00:00Z",
        },
        appearance: defaultDashboardAppearance,
        layout: defaultDashboardLayout,
      },
    ]);
    fetchPanelsMock.mockImplementation(async (dashboardId: string) =>
      dashboardId === "dashboard-1"
        ? [
            {
              id: "panel-1",
              dashboardId,
              title: "CPU Usage",
              type: "output" as const,
              meta: {
                createdBy: "system",
                createdAt: "2026-03-14T12:00:00Z",
                lastUpdated: "2026-03-14T12:30:00Z",
              },
              appearance: defaultPanelAppearance,
              config: { outputId: "output-1", controls: [] },
            },
          ]
        : [
            {
              id: "panel-2",
              dashboardId,
              title: "Revenue Pulse",
              type: "output" as const,
              meta: {
                createdBy: "system",
                createdAt: "2026-03-14T13:00:00Z",
                lastUpdated: "2026-03-14T13:30:00Z",
              },
              appearance: defaultPanelAppearance,
              config: { outputId: "output-2", controls: [] },
            },
          ],
    );

    renderApp();

    await waitFor(() =>
      expect(screen.getByRole("heading", { name: "Revenue Pulse" })).toBeInTheDocument(),
    );

    fireEvent.click(screen.getByRole("button", { name: "Operations" }));

    await waitFor(() =>
      expect(screen.getByRole("heading", { name: "CPU Usage" })).toBeInTheDocument(),
    );
    expect(screen.getByRole("button", { name: "Move CPU Usage panel" })).toBeInTheDocument();
  });

  // HEL-745: F-082 had left the top-bar icon as the single canonical theme
  // toggle; this ticket removed it too — the toggle now lives exclusively in
  // Settings' Appearance section (see SettingsPage.test.tsx for its coverage,
  // moved from the "toggles theme from the top-bar toggle button" test that
  // used to live here). This test guards the command bar staying empty of it.
  it("renders no theme-toggle button in the command bar", async () => {
    fetchDashboardsMock.mockResolvedValue([]);
    fetchPanelsMock.mockResolvedValue([]);

    renderApp();

    await waitFor(() => expect(document.documentElement.dataset.theme).toBe("dark"));

    expect(screen.queryByRole("button", { name: "Switch to light theme" })).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Switch to dark theme" })).not.toBeInTheDocument();
  });

  it("collapses and expands the dashboard list", async () => {
    fetchDashboardsMock.mockResolvedValue([
      {
        id: "dashboard-1",
        name: "Operations",
        meta: {
          createdBy: "system",
          createdAt: "2026-03-14T10:00:00Z",
          lastUpdated: "2026-03-14T10:00:00Z",
        },
        appearance: defaultDashboardAppearance,
        layout: defaultDashboardLayout,
      },
    ]);
    fetchPanelsMock.mockResolvedValue([]);

    renderApp();

    // HEL-1574: collapse is the context list's own header button; collapsing keeps the rail (every section stays
    // one click away) and an "Expand list" control at the rail foot restores the list.
    const collapseButton = await screen.findByRole("button", { name: "Collapse list" });
    expect(collapseButton).toHaveAttribute("title", "Collapse list");
    expect(screen.getByRole("heading", { name: "Dashboards" })).toBeInTheDocument();
    fireEvent.click(collapseButton);

    await waitFor(() =>
      expect(screen.getByRole("button", { name: "Expand list" })).toBeInTheDocument(),
    );
    expect(screen.queryByRole("heading", { name: "Dashboards" })).not.toBeInTheDocument();
    expect(
      within(screen.getByRole("navigation", { name: "Main navigation" })).getByRole("link", {
        name: "Data Pipelines",
      }),
    ).toBeInTheDocument();

    fireEvent.click(screen.getByRole("button", { name: "Expand list" }));
    await waitFor(() =>
      expect(screen.getByRole("heading", { name: "Dashboards" })).toBeInTheDocument(),
    );
  });

  it("saves dashboard appearance changes", async () => {
    fetchDashboardsMock.mockResolvedValue([
      {
        id: "dashboard-1",
        name: "Operations",
        meta: {
          createdBy: "system",
          createdAt: "2026-03-14T10:00:00Z",
          lastUpdated: "2026-03-14T10:00:00Z",
        },
        appearance: defaultDashboardAppearance,
        layout: defaultDashboardLayout,
      },
    ]);
    fetchPanelsMock.mockResolvedValue([]);
    updateDashboardAppearanceMock.mockResolvedValue({
      id: "dashboard-1",
      name: "Operations",
      meta: {
        createdBy: "system",
        createdAt: "2026-03-14T10:00:00Z",
        lastUpdated: "2026-03-14T11:00:00Z",
      },
      appearance: {
        background: "#123456",
        gridBackground: "#234567",
      },
      layout: defaultDashboardLayout,
    });

    renderApp();

    const customizeDashboardButton = await screen.findByRole("button", {
      name: "Customize dashboard appearance",
    });
    fireEvent.click(customizeDashboardButton);
    // HEL-2029: the colour inputs belong to the Color kind; a default dashboard opens on Default.
    fireEvent.click(await screen.findByRole("radio", { name: "Color" }));

    await waitFor(() =>
      expect(screen.getByLabelText("Dashboard background color")).toBeInTheDocument(),
    );

    fireEvent.change(screen.getByLabelText("Dashboard background color"), {
      target: { value: "#123456" },
    });
    fireEvent.change(screen.getByLabelText("Dashboard grid background color"), {
      target: { value: "#234567" },
    });
    fireEvent.click(screen.getByRole("button", { name: "Save dashboard style" }));

    await waitFor(() =>
      expect(updateDashboardAppearanceMock).toHaveBeenCalledWith("dashboard-1", {
        background: "#123456",
        gridBackground: "#234567",
      }),
    );
  });
});
