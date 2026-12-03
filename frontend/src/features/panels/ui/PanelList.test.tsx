import { act, fireEvent, screen, waitFor, within } from "@testing-library/react";
import {
  createPanel as createPanelRequest,
  fetchPanels as fetchPanelsRequest,
} from "../services/panelService";
import { createDashboard as createDashboardRequest } from "../../dashboards/services/dashboardService";
import { renderWithStore } from "../../../test/renderWithStore";
import { PanelGrid } from "./grid/PanelGrid";
import { PanelList } from "./PanelList";
import {
  defaultMeta,
  defaultDashboardAppearance,
  defaultDashboardLayout,
} from "../test/PanelListHelpers";

// PanelCreationModal uses <dialog> showModal/close which jsdom doesn't implement.
// Stub showModal to set the `open` attribute so dialog contents are accessible.
beforeEach(() => {
  HTMLDialogElement.prototype.showModal = jest.fn(function (this: HTMLDialogElement) {
    this.setAttribute("open", "");
  });
  HTMLDialogElement.prototype.close = jest.fn(function (this: HTMLDialogElement) {
    this.removeAttribute("open");
  });
});

jest.mock("./grid/PanelGrid", () => {
  const React = require("react") as typeof import("react");
  return {
    PanelGrid: jest.fn(
      ({ panels }: { panels: { id: string; title: string }[]; zoomLevel?: number }) =>
        React.createElement(
          "div",
          null,
          ...panels.map((p) =>
            React.createElement(
              "div",
              { key: p.id },
              React.createElement("h3", null, p.title),
              React.createElement("button", {
                type: "button",
                "aria-label": `Move ${p.title} panel`,
              }),
              React.createElement("button", {
                type: "button",
                "aria-label": `${p.title} panel actions`,
              }),
            ),
          ),
        ),
    ),
  };
});

const MockPanelGrid = jest.mocked(PanelGrid);

jest.mock("../services/panelService", () => ({
  createPanel: jest.fn(),
  fetchPanels: jest.fn(),
  updatePanelAppearance: jest.fn(),
}));

jest.mock("../../dashboards/services/dashboardService", () => ({
  createDashboard: jest.fn(),
}));

// HEL-1600 -- stands in for GET /api/pipelines, which this test reaches but does not exercise
// (the network guard fails an unmocked request); rejects (a plain Error) in place of the AxiosError network failure.
jest.mock("../../pipelines/services/pipelineService", () => ({
  ...jest.requireActual("../../pipelines/services/pipelineService"),
  getPipelines: jest.fn(() =>
    Promise.reject(new Error("getPipelines: unmocked request stubbed (HEL-1600)")),
  ),
}));

// HEL-1600 -- stands in for GET /api/data-sources, which this test reaches but does not exercise
// (the network guard fails an unmocked request); rejects (a plain Error) in place of the AxiosError network failure.
jest.mock("../../sources/services/dataSourceService", () => ({
  ...jest.requireActual("../../sources/services/dataSourceService"),
  fetchSources: jest.fn(() =>
    Promise.reject(new Error("fetchSources: unmocked request stubbed (HEL-1600)")),
  ),
}));

jest.mock("../../auth/services/authService", () => ({
  updateUserPreferencesRequest: jest.fn().mockResolvedValue({ accentColor: null, zoomLevels: {} }),
}));

const createPanelMock = jest.mocked(createPanelRequest);

const fetchPanelsMock = jest.mocked(fetchPanelsRequest);

const createDashboardMock = jest.mocked(createDashboardRequest);

describe("PanelList", () => {
  beforeEach(() => {
    MockPanelGrid.mockClear();
    createPanelMock.mockReset();
    fetchPanelsMock.mockReset();
    createDashboardMock.mockReset();
  });

  it("renders the first-run drop zone once the dashboards fetch resolves to zero (F-201, HEL-1209)", () => {
    renderWithStore(<PanelList />, {
      dashboards: {
        items: [],
        selectedDashboardId: null,
        // HEL-528 evaluation-1.md CR3 — the empty-state CTA is only trustworthy
        // once the dashboards fetch has actually resolved; see the
        // "does not render the CTA while the dashboards fetch is in flight"
        // test below for the other half of this behavior.
        status: "succeeded",
      },
      panels: {
        items: [],
        status: "idle",
      },
    });

    expect(screen.getByRole("region", { name: "Build your first dashboard" })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Choose a file" })).toBeInTheDocument();
    expect(screen.queryByText("No dashboards yet")).not.toBeInTheDocument();
  });

  it("keeps the plain 'No dashboards yet' empty state when the dashboards fetch FAILED, since an empty list is then not a settled zero (HEL-1209)", () => {
    renderWithStore(<PanelList />, {
      dashboards: { items: [], selectedDashboardId: null, status: "failed" },
      panels: { items: [], status: "idle" },
    });

    expect(screen.getByText("No dashboards yet")).toBeInTheDocument();
    expect(
      screen.queryByRole("region", { name: "Build your first dashboard" }),
    ).not.toBeInTheDocument();
  });

  it("does not render the 'No dashboards yet' CTA while the dashboards fetch is in flight (idle), and shows a skeleton instead (HEL-528 evaluation-1.md CR3)", () => {
    const { container } = renderWithStore(<PanelList />, {
      dashboards: {
        items: [],
        selectedDashboardId: null,
        status: "idle",
      },
      panels: {
        items: [],
        status: "idle",
      },
    });

    // No false "you have zero dashboards" claim while the dashboards fetch
    // has not yet resolved — and never a bare blank frame either (ticket
    // rule 6: "never render nothing during load"). `[aria-label="Loading
    // panels"]` (not `.panel-grid-shell`, evaluation-2.md non-blocking #5 —
    // that class is shared with the resolved `PanelGrid`, so it can't
    // distinguish "skeleton showing" from "resolved grid showing" in general,
    // even though it happens to be unambiguous in this specific state).
    expect(screen.queryByText("No dashboards yet")).not.toBeInTheDocument();
    expect(container.querySelector('[aria-label="Loading panels"]')).toBeInTheDocument();
  });

  it("does not render the 'No dashboards yet' CTA while the dashboards fetch is in flight (loading), and shows a skeleton instead (HEL-528 evaluation-1.md CR3)", () => {
    const { container } = renderWithStore(<PanelList />, {
      dashboards: {
        items: [],
        selectedDashboardId: null,
        status: "loading",
      },
      panels: {
        items: [],
        status: "idle",
      },
    });

    expect(screen.queryByText("No dashboards yet")).not.toBeInTheDocument();
    expect(container.querySelector('[aria-label="Loading panels"]')).toBeInTheDocument();
  });

  it("the step-by-step checklist's 'New dashboard' action creates a dashboard (F-003, HEL-1209)", async () => {
    createDashboardMock.mockResolvedValueOnce({
      id: "dashboard-new",
      name: "Untitled dashboard",
      meta: defaultMeta,
      appearance: defaultDashboardAppearance,
      layout: defaultDashboardLayout,
    });

    renderWithStore(<PanelList />, {
      dashboards: {
        items: [],
        selectedDashboardId: null,
        status: "succeeded",
      },
      panels: {
        items: [],
        status: "idle",
      },
    });

    fireEvent.click(screen.getByRole("button", { name: "Set up step by step" }));
    await act(async () => {
      fireEvent.click(screen.getByRole("button", { name: "New dashboard" }));
      await waitFor(() => expect(createDashboardMock).toHaveBeenCalledWith("Untitled dashboard"));
    });
  });

  // HEL-548/HEL-770 D6/task 3.3/3.5 — a failed create renders the SAME
  // surface's error-intent treatment, carrying the thunk's own (D6) specific
  // message — not a hardcoded generic string. Driven through the rewired
  // CTA (useCreateDashboardAction's cta.onClick, task 3.2/4.3), not a
  // leftover local handler, so a hook that silently swallowed the rejection
  // would fail this test.
  it("a failed dashboard create from the empty state renders an announced, error-intent empty state carrying the specific rejection message (HEL-770)", async () => {
    createDashboardMock.mockRejectedValueOnce({
      isAxiosError: true,
      response: { data: { error: "Workspace dashboard limit reached." } },
    });

    // HEL-1209: a settled-empty workspace now lands on the drop zone, so this plain empty state is
    // reachable only when the dashboards fetch failed (the checklist path is covered in
    // PanelList.onboarding.test.tsx).
    renderWithStore(<PanelList />, {
      dashboards: {
        items: [],
        selectedDashboardId: null,
        status: "failed",
      },
      panels: {
        items: [],
        status: "idle",
      },
    });

    fireEvent.click(screen.getByRole("button", { name: "New dashboard" }));
    await waitFor(() => expect(createDashboardMock).toHaveBeenCalled());

    const errorState = await screen.findByRole("alert");
    expect(within(errorState).getByText("Couldn't create dashboard")).toBeInTheDocument();
    expect(within(errorState).getByText("Workspace dashboard limit reached.")).toBeInTheDocument();
    // The ordinary neutral copy/title must NOT still be present alongside it.
    expect(screen.queryByText("No dashboards yet")).not.toBeInTheDocument();
  });

  it("the ordinary 'No dashboards yet' empty state stays neutral, with no alert role, when no create has failed", () => {
    renderWithStore(<PanelList />, {
      dashboards: {
        items: [],
        selectedDashboardId: null,
        status: "failed",
      },
      panels: {
        items: [],
        status: "idle",
      },
    });

    expect(screen.getByText("No dashboards yet")).toBeInTheDocument();
    expect(screen.queryByRole("alert")).not.toBeInTheDocument();
  });

  it("renders a 'select a dashboard' empty state when dashboards exist but none is selected (F-201)", () => {
    renderWithStore(<PanelList />, {
      dashboards: {
        items: [
          {
            id: "dashboard-1",
            name: "Operations",
            meta: defaultMeta,
            appearance: defaultDashboardAppearance,
            layout: defaultDashboardLayout,
          },
        ],
        selectedDashboardId: null,
      },
      panels: {
        items: [],
        status: "idle",
      },
    });

    expect(screen.getByText("No dashboard open")).toBeInTheDocument();
    expect(screen.getByText("Choose a dashboard from the list, or press ⌘K.")).toBeInTheDocument();
  });

  // HEL-1782 owner ruling 2: a user who owns nothing but has dashboards shared with them gets the first-run drop zone
  // (not "No dashboard open") when no dashboard is open; an owner keeps "No dashboard open" (the test above).
  it("renders the first-run drop zone, not 'No dashboard open', for a shared-only user with nothing open", () => {
    renderWithStore(<PanelList />, {
      auth: { status: "authenticated", currentUser: { id: "me" } as never },
      dashboards: {
        items: [
          {
            id: "dashboard-1",
            name: "Theirs",
            accessRole: "viewer",
            ownerId: "other",
            meta: defaultMeta,
            appearance: defaultDashboardAppearance,
            layout: defaultDashboardLayout,
          },
        ],
        selectedDashboardId: null,
        status: "succeeded",
      },
      panels: { items: [], status: "idle" },
    });
    expect(screen.getByRole("region", { name: "Build your first dashboard" })).toBeInTheDocument();
    expect(screen.queryByText("No dashboard open")).toBeNull();
  });

  it("keeps 'No dashboard open' for an owner once the dashboards have loaded (HEL-1782 owner control)", () => {
    renderWithStore(<PanelList />, {
      auth: { status: "authenticated", currentUser: { id: "me" } as never },
      dashboards: {
        items: [
          {
            id: "dashboard-1",
            name: "Mine",
            accessRole: "owner",
            ownerId: "me",
            meta: defaultMeta,
            appearance: defaultDashboardAppearance,
            layout: defaultDashboardLayout,
          },
        ],
        selectedDashboardId: null,
        status: "succeeded",
      },
      panels: { items: [], status: "idle" },
    });
    expect(screen.getByText("No dashboard open")).toBeInTheDocument();
    expect(screen.queryByRole("region", { name: "Build your first dashboard" })).toBeNull();
  });
});
