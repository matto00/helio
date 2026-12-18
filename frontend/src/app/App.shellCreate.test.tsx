import { fireEvent, screen, waitFor, within } from "@testing-library/react";
import {
  getConversation as getConversationRequest,
  listConversations as listConversationsRequest,
} from "../features/assistant/services/assistantConversationsService";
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
import { defaultDashboardAppearance, defaultDashboardLayout, renderApp } from "./test/AppFixtures";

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

  // HEL-665 tasks.md 5.9-5.14 — the command-bar quick-launcher trigger + overlay (design.md D5-D7).
  describe("quick-launcher", () => {
    // A real, non-empty conversation (rather than an empty list) so every test below can wait for
    // its content to settle -- the fetch-and-select round trip resolving is what the awaited
    // assertion actually depends on, keeping every state update inside act().
    beforeEach(() => {
      listConversationsMock.mockResolvedValue([
        {
          id: "conv-1",
          title: "Netflix dashboard build",
          pinned: false,
          updatedAt: "2026-08-01T00:00:00Z",
        },
      ]);
      getConversationMock.mockResolvedValue({
        id: "conv-1",
        title: "Netflix dashboard build",
        pinned: false,
        updatedAt: "2026-08-01T00:00:00Z",
        transcript: [{ role: "user", content: [{ blockType: "text", text: "Hello there" }] }],
      });
    });

    it("shows the quick-launcher trigger on a non-chat route", async () => {
      fetchDashboardsMock.mockResolvedValue([]);
      fetchPanelsMock.mockResolvedValue([]);

      renderApp({ initialPath: "/pipelines" });

      expect(await screen.findByRole("button", { name: "Open assistant" })).toBeInTheDocument();
    });

    it("clicking the trigger opens the overlay without changing the URL", async () => {
      fetchDashboardsMock.mockResolvedValue([]);
      fetchPanelsMock.mockResolvedValue([]);

      renderApp({ initialPath: "/pipelines" });

      const trigger = await screen.findByRole("button", { name: "Open assistant" });
      fireEvent.click(trigger);

      const dialog = screen.getByRole("dialog", { name: "Assistant conversation", hidden: true });
      expect(dialog).toHaveAttribute("open");
      expect(screen.getByRole("navigation", { name: "Breadcrumb" })).toHaveTextContent(
        "Data Pipelines",
      );
      await screen.findByText("Hello there");
    });

    // HEL-496 `palette-takes-k-launcher-moves` resolution — the command palette now owns
    // Cmd/Ctrl+K; the quick-launcher rebinds to Cmd/Ctrl+J.
    it("opens the overlay via the Cmd/Ctrl+J keyboard shortcut", async () => {
      fetchDashboardsMock.mockResolvedValue([]);
      fetchPanelsMock.mockResolvedValue([]);

      renderApp({ initialPath: "/pipelines" });
      await screen.findByRole("button", { name: "Open assistant" });

      fireEvent.keyDown(window, { key: "j", ctrlKey: true });

      const dialog = screen.getByRole("dialog", { name: "Assistant conversation", hidden: true });
      expect(dialog).toHaveAttribute("open");
      await screen.findByText("Hello there");
    });

    it("Cmd/Ctrl+K no longer opens the quick-launcher (it opens the command palette instead)", async () => {
      fetchDashboardsMock.mockResolvedValue([]);
      fetchPanelsMock.mockResolvedValue([]);

      renderApp({ initialPath: "/pipelines" });
      await screen.findByRole("button", { name: "Open assistant" });

      fireEvent.keyDown(window, { key: "k", ctrlKey: true });

      // Neither dialog exposes role="dialog" via testing-library's role query while closed (no
      // `open` attribute), so assert directly against the DOM nodes by their distinguishing class.
      const quickLauncherDialog = document.querySelector(".quick-launcher-overlay");
      expect(quickLauncherDialog).not.toHaveAttribute("open");
      const paletteDialog = document.querySelector(".command-palette");
      expect(paletteDialog).toHaveAttribute("open");
    });

    it("closes the overlay on Escape", async () => {
      fetchDashboardsMock.mockResolvedValue([]);
      fetchPanelsMock.mockResolvedValue([]);

      renderApp({ initialPath: "/pipelines" });
      fireEvent.click(await screen.findByRole("button", { name: "Open assistant" }));

      const dialog = screen.getByRole("dialog", { name: "Assistant conversation", hidden: true });
      expect(dialog).toHaveAttribute("open");
      await screen.findByText("Hello there");

      fireEvent.keyDown(window, { key: "Escape" });

      await waitFor(() => expect(dialog).not.toHaveAttribute("open"));
    });

    it("the Browse all conversations link navigates to /chat and closes the overlay", async () => {
      fetchDashboardsMock.mockResolvedValue([]);
      fetchPanelsMock.mockResolvedValue([]);

      renderApp({ initialPath: "/pipelines" });
      fireEvent.click(await screen.findByRole("button", { name: "Open assistant" }));

      const dialog = screen.getByRole("dialog", { name: "Assistant conversation", hidden: true });
      await screen.findByText("Hello there");
      fireEvent.click(screen.getByRole("link", { name: "Browse all conversations →" }));

      await waitFor(() => expect(dialog).not.toHaveAttribute("open"));
      await waitFor(() => expect(document.querySelector(".chat-page")).toBeInTheDocument());
    });

    it("shows the same active conversation the /chat nav page shows for the same selection", async () => {
      fetchDashboardsMock.mockResolvedValue([]);
      fetchPanelsMock.mockResolvedValue([]);

      renderApp({ initialPath: "/chat" });

      // /chat itself shows the shared conversation content.
      await waitFor(() => expect(screen.getByText("Hello there")).toBeInTheDocument());

      // Navigate away, then open the quick-launcher from a different route — the SAME Redux
      // slice/component means the same content renders again, with no second independent copy.
      const sidebarNav = screen.getByRole("navigation", { name: "Main navigation" });
      fireEvent.click(within(sidebarNav).getByRole("link", { name: "Data Pipelines" }));
      await waitFor(() => expect(screen.queryByText("Hello there")).not.toBeInTheDocument());

      fireEvent.click(await screen.findByRole("button", { name: "Open assistant" }));

      await waitFor(() => expect(screen.getByText("Hello there")).toBeInTheDocument());
    });
  });

  // HEL-516 design.md D1/D3 — the reach requirement itself. jsdom is legitimate here for DOM
  // PRESENCE (does exactly one dialog exist), never for focus/visibility/computed style
  // (evidence rule 3) — the real-browser reach proof lives in the committed Playwright spec
  // (tasks.md 5.1).
  describe("HEL-516 shell-mounted create surfaces", () => {
    it("mounts AddSourceModal from a non-/sources route when addModalOpen is set", async () => {
      fetchDashboardsMock.mockResolvedValue([]);
      fetchPanelsMock.mockResolvedValue([]);

      renderApp({ initialPath: "/pipelines", sources: { addModalOpen: true } });

      expect(
        await screen.findByRole("dialog", { name: "Add data source", hidden: true }),
      ).toBeInTheDocument();
    });

    it("does NOT double-mount AddSourceModal on /sources itself (the owning route mounts its own)", async () => {
      fetchDashboardsMock.mockResolvedValue([]);
      fetchPanelsMock.mockResolvedValue([]);
      fetchSourcesMock.mockResolvedValue([]);

      renderApp({ initialPath: "/sources", sources: { addModalOpen: true } });

      await waitFor(() =>
        expect(
          screen.getAllByRole("dialog", { name: "Add data source", hidden: true }),
        ).toHaveLength(1),
      );
    });

    it("mounts OutputPicker from a non-/ route when the store's panels already belong to the selected dashboard", async () => {
      // HEL-516: `fetchDashboards` resolving with `[]` would clear the preloaded
      // `selectedDashboardId` (dashboardsSlice's own `fetchDashboards.fulfilled` reducer) — resolve
      // with the SAME dashboard the preloaded state already selects, so the mount effect's refetch
      // doesn't fight the fixture.
      fetchDashboardsMock.mockResolvedValue([
        {
          id: "dash-1",
          name: "Dash",
          meta: {
            createdBy: "system",
            createdAt: "2026-03-14T00:00:00Z",
            lastUpdated: "2026-03-14T00:00:00Z",
          },
          appearance: defaultDashboardAppearance,
          layout: defaultDashboardLayout,
        },
      ]);
      fetchPanelsMock.mockResolvedValue([
        makeOutputPanel({ id: "panel-1", dashboardId: "dash-1", title: "Existing" }),
      ]);

      renderApp({
        initialPath: "/pipelines",
        dashboards: {
          items: [
            {
              id: "dash-1",
              name: "Dash",
              meta: {
                createdBy: "system",
                createdAt: "2026-03-14T00:00:00Z",
                lastUpdated: "2026-03-14T00:00:00Z",
              },
              appearance: defaultDashboardAppearance,
              layout: defaultDashboardLayout,
            },
          ],
          selectedDashboardId: "dash-1",
        },
        panels: {
          panelCreationModalOpen: true,
          items: [makeOutputPanel({ id: "panel-1", dashboardId: "dash-1", title: "Existing" })],
        },
      });

      expect(
        await screen.findByRole("dialog", { name: "Add panel", hidden: true }),
      ).toBeInTheDocument();
    });

    it("withholds OutputPicker off-route when the store's panels belong to a DIFFERENT dashboard (design.md D3b — never pass stale/wrong panels)", async () => {
      fetchDashboardsMock.mockResolvedValue([]);
      fetchPanelsMock.mockResolvedValue([]);

      renderApp({
        initialPath: "/pipelines",
        dashboards: { selectedDashboardId: "dash-2" },
        panels: {
          panelCreationModalOpen: true,
          items: [makeOutputPanel({ id: "panel-1", dashboardId: "dash-OTHER", title: "Stale" })],
        },
      });

      // Withheld immediately: the mismatch is visible on the very first render, before any
      // fetch could plausibly resolve.
      expect(
        screen.queryByRole("dialog", { name: "Add panel", hidden: true }),
      ).not.toBeInTheDocument();
      // And it re-dispatches the fetch for the CORRECT dashboard rather than rendering the
      // picker over the mismatched items.
      await waitFor(() => expect(fetchPanelsMock).toHaveBeenCalledWith("dash-2"));
    });

    // evaluation-1.md CR3 — the `items.length === 0 && loadedDashboardId === selectedDashboardId
    // && status === "succeeded"` fallback arm in `currentDashboardPanelsReady`, added because
    // `panelsMatchDashboard` alone can never call a GENUINELY empty dashboard "ready" (it
    // requires reading `items[0].dashboardId`, which doesn't exist when `items` is `[]`).
    // WHAT THIS PROVES: the shell mount renders `OutputPicker` off-route for a dashboard with
    // zero panels, once its fetch has resolved — not merely "doesn't crash", but that the
    // fallback arm is REACHED and evaluates true. WHAT THIS CANNOT PROVE: anything about the
    // picker's own rendered content (the "already on this board" marking) for that dashboard —
    // that parity claim is the separate, real-browser assertion task 1.2a asked for
    // (`e2e/hel516-palette-quick-create.spec.ts`). FAILABLE BY MUTATION: deleting this fallback
    // arm (leaving only `panelsMatchDashboard`) turns this red — verified during development by
    // removing it and observing the picker fail to open.
    it("mounts OutputPicker off-route for a dashboard with GENUINELY zero panels, once its fetch has resolved", async () => {
      fetchDashboardsMock.mockResolvedValue([
        {
          id: "dash-empty",
          name: "Empty",
          meta: {
            createdBy: "system",
            createdAt: "2026-03-14T00:00:00Z",
            lastUpdated: "2026-03-14T00:00:00Z",
          },
          appearance: defaultDashboardAppearance,
          layout: defaultDashboardLayout,
        },
      ]);
      // The dashboard genuinely has zero panels: the fetch resolves with `[]`, exactly like a
      // real "just created, nothing placed yet" dashboard.
      fetchPanelsMock.mockResolvedValue([]);

      renderApp({
        initialPath: "/pipelines",
        dashboards: {
          items: [
            {
              id: "dash-empty",
              name: "Empty",
              meta: {
                createdBy: "system",
                createdAt: "2026-03-14T00:00:00Z",
                lastUpdated: "2026-03-14T00:00:00Z",
              },
              appearance: defaultDashboardAppearance,
              layout: defaultDashboardLayout,
            },
          ],
          selectedDashboardId: "dash-empty",
        },
        panels: { panelCreationModalOpen: true, items: [] },
      });

      // The mount effect's own re-fetch dispatch resolves `fetchPanelsMock` (mocked above) with
      // `[]`, which is what flips `status` to "succeeded" and `loadedDashboardId` to
      // "dash-empty" — the fallback arm's precondition.
      expect(
        await screen.findByRole("dialog", { name: "Add panel", hidden: true }),
      ).toBeInTheDocument();
    });
  });
});
