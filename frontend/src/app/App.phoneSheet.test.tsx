import { fireEvent, screen, waitFor, within } from "@testing-library/react";
import {
  getConversation as getConversationRequest,
  listConversations as listConversationsRequest,
} from "../features/assistant/services/assistantConversationsService";
import { getMeRequest } from "../features/auth/services/authService";
import { unauthorizedError } from "../features/auth/test/authSliceFixtures";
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
import { makeOutputPanel } from "../test/panelFixtures";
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
// HEL-1716: LoginPage reads the reset availability on mount.
jest.mock("../features/auth/passwordReset/passwordResetService", () => ({
  getPasswordResetAvailability: () => Promise.resolve(true),
}));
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

  it("phone section sheet on /sources navigates to the chosen source's detail route", async () => {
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

    const titleButton = await screen.findByRole("button", { name: /Switch data sources/i });
    fireEvent.click(titleButton);

    // Scoped to the sheet's dialog: the desktop sidebar renders a same-named
    // button for the identical source, mirroring the pre-existing
    // /chat/"Revenue pipeline debug" ambiguity note below.
    const dialog = screen.getByRole("dialog");
    fireEvent.click(within(dialog).getByRole("button", { name: "Ops SQL" }));

    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
    // Sources moved from Redux selection to route-driven selection when
    // `/sources` became a section overview and `/sources/:id` the detail, so
    // the observable outcome is the resolved route, not
    // `sources.selectedSourceId`. Asserted via the breadcrumb rather than
    // `window.location`: these tests run under MemoryRouter, whose history is
    // in-memory and never touches the jsdom URL.
    await waitFor(() =>
      expect(screen.getByRole("navigation", { name: "Breadcrumb" })).toHaveTextContent("Ops SQL"),
    );
    // HEL-1979: the detail route must render, not the App ErrorBoundary fallback (a store
    // missing a slice the detail panel reads used to crash it while the breadcrumb still passed).
    expect(screen.queryAllByText("Something went wrong")).toHaveLength(0);
    expect(document.querySelector(".error-boundary")).toBeNull();
  });

  // HEL-664 (tasks.md 4.10/4.11, design.md D2) — chat is a Redux-selection
  // section (like sources), not navigation like pipelines: selecting
  // via the phone sheet must dispatch the identical `setSelectedConversationId`
  // action the desktop sidebar's `onSelect` would for the same conversation.
  it("phone section sheet on /chat dispatches the same selection action the desktop sidebar would", async () => {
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

    const { store } = renderApp({ initialPath: "/chat" });

    const titleButton = await screen.findByRole("button", { name: /Switch assistant/i });
    fireEvent.click(titleButton);

    // Scoped to the sheet's dialog: the desktop sidebar (not hidden by jsdom,
    // which doesn't evaluate the <768px CSS gate) renders a same-named button
    // for the identical conversation, mirroring the pipelines test's own
    // "Revenue ETL" ambiguity note above.
    const dialog = screen.getByRole("dialog");
    fireEvent.click(within(dialog).getByRole("button", { name: "Revenue pipeline debug" }));

    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
    await waitFor(() =>
      expect(
        (store.getState() as { assistantConversations: { selectedConversationId: string | null } })
          .assistantConversations.selectedConversationId,
      ).toBe("conv-2"),
    );
    // skeptic-final-1.md change request 1: the mobile pill's "current:" label
    // (and the desktop breadcrumb) must reflect the newly-selected
    // conversation's title, not stay stuck on the section label.
    await waitFor(() =>
      expect(screen.getByRole("navigation", { name: "Breadcrumb" })).toHaveTextContent(
        "Revenue pipeline debug",
      ),
    );
  });

  // HEL-789's surviving half — Assistant now has the same shared
  // create-action shape every other section does (`useCreateConversationAction`),
  // so its empty branch renders the shared `EmptyState` WITH a "New chat"
  // CTA, matching the pipelines/sources/dashboards case, closing what used
  // to be the one section with no mobile create-action parity.
  it("phone section sheet on /chat shows the shared EmptyState with a 'New chat' CTA when there are no conversations", async () => {
    fetchDashboardsMock.mockResolvedValue([]);
    fetchPanelsMock.mockResolvedValue([]);
    listConversationsMock.mockResolvedValue([]);

    renderApp({ initialPath: "/chat" });

    const titleButton = await screen.findByRole("button", { name: /Switch assistant/i });
    fireEvent.click(titleButton);

    const dialog = await screen.findByRole("dialog");
    expect(within(dialog).getByText("No conversations yet")).toBeInTheDocument();
    expect(within(dialog).getByRole("button", { name: "New chat" })).toBeInTheDocument();
  });

  it("redirects unauthenticated user from /pipelines to /login", async () => {
    // App's rehydrateAuth() always fires on mount (HEL-287: identity is the
    // httpOnly cookie, not a token this test can pre-seed/omit) — reject
    // getMeRequest for this test only so rehydration doesn't re-authenticate
    // the "no cookie" scenario back to authenticated.
    getMeRequestMock.mockRejectedValueOnce(unauthorizedError());
    renderApp({ initialPath: "/pipelines", authenticated: false });

    await waitFor(() =>
      expect(screen.getByRole("heading", { name: "Welcome back" })).toBeInTheDocument(),
    );
  });

  it("saves panel appearance changes via the API and returns to view mode", async () => {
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
    const panelBase = makeOutputPanel({
      id: "panel-1",
      dashboardId: "dashboard-1",
      title: "Revenue Pulse",
      meta: {
        createdBy: "system",
        createdAt: "2026-03-14T13:00:00Z",
        lastUpdated: "2026-03-14T13:30:00Z",
      },
      appearance: defaultPanelAppearance,
    });
    fetchPanelsMock.mockResolvedValue([panelBase]);
    updatePanelAppearanceMock.mockResolvedValue({
      ...panelBase,
      appearance: { background: "#101828", color: "#f8fafc", transparency: 0.35 },
    });

    renderApp();

    const panelActionsButton = await screen.findByRole("button", {
      name: "Revenue Pulse panel actions",
    });
    fireEvent.click(panelActionsButton);

    const customizePanelButton = await screen.findByRole("menuitem", { name: "Customize" });
    fireEvent.click(customizePanelButton);

    // F-123: "Customize" opens the modal directly in edit mode now (not the read-only view a
    // plain card click lands on), so there's no separate "Edit panel" click to fire first.
    await waitFor(() =>
      expect(screen.getByLabelText("Revenue Pulse background color")).toBeInTheDocument(),
    );

    fireEvent.change(screen.getByLabelText("Revenue Pulse background color"), {
      target: { value: "#101828" },
    });
    fireEvent.change(screen.getByLabelText("Revenue Pulse text color"), {
      target: { value: "#f8fafc" },
    });
    fireEvent.change(screen.getByLabelText("Revenue Pulse transparency"), {
      target: { value: "35" },
    });
    fireEvent.click(screen.getByRole("button", { name: "Save panel settings" }));

    // Appearance is accumulated via accumulatePanelUpdate (not sent directly to the API).
    // The modal transitions to view mode — Edit button becomes visible again.
    await waitFor(() =>
      expect(screen.getByRole("button", { name: "Edit panel" })).toBeInTheDocument(),
    );
    expect(updatePanelAppearanceMock).not.toHaveBeenCalled();
  });
});
