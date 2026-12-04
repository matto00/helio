import { act, fireEvent, screen } from "@testing-library/react";
import { waitFor } from "@testing-library/react";
import {
  createDashboard as createDashboardRequest,
  deleteDashboard as deleteDashboardRequest,
  duplicateDashboard as duplicateDashboardRequest,
  renameDashboard as renameDashboardRequest,
} from "../services/dashboardService";
import { renderWithStore } from "../../../test/renderWithStore";
import { DashboardList } from "./DashboardList";
import { defaultMeta } from "../test/DashboardListFixtures";

jest.mock("../services/dashboardFolderService", () =>
  require("../test/DashboardListMockFactories").dashboardFolderServiceMock(),
);

jest.mock("../services/dashboardService", () =>
  require("../test/DashboardListMockFactories").dashboardServiceMock(),
);

const createDashboardMock = jest.mocked(createDashboardRequest);
const deleteDashboardMock = jest.mocked(deleteDashboardRequest);
const duplicateDashboardMock = jest.mocked(duplicateDashboardRequest);
const renameDashboardMock = jest.mocked(renameDashboardRequest);

function openActionsMenu(dashboardName: string) {
  fireEvent.click(screen.getByRole("button", { name: `${dashboardName} actions` }));
}

describe("DashboardList", () => {
  beforeEach(() => {
    createDashboardMock.mockReset();
    deleteDashboardMock.mockReset();
    duplicateDashboardMock.mockReset();
    renameDashboardMock.mockReset();
  });

  it("clear button is not rendered when filter is empty", () => {
    renderWithStore(<DashboardList />, {
      dashboards: {
        items: [
          { id: "dashboard-1", name: "Operations", meta: defaultMeta },
          { id: "dashboard-2", name: "Executive", meta: defaultMeta },
        ],
        selectedDashboardId: "dashboard-1",
        status: "succeeded",
      },
      panels: {
        items: [],
      },
    });

    // Clear button should not be present initially
    expect(screen.queryByRole("button", { name: "Clear filter" })).not.toBeInTheDocument();

    const filterInput = screen.getByLabelText("Filter dashboards by name");
    fireEvent.change(filterInput, { target: { value: "exec" } });

    expect(screen.getByRole("button", { name: "Clear filter" })).toBeInTheDocument();

    fireEvent.click(screen.getByRole("button", { name: "Clear filter" }));

    expect(screen.queryByRole("button", { name: "Clear filter" })).not.toBeInTheDocument();
  });

  // F-029 — the active-filtered-out badge used to be an absolutely-positioned
  // `::after` pseudo-element pinned at a fixed offset, independent of the
  // name's own truncating flex box, so a long enough name rendered under it.
  // It's now a real DOM sibling inside `.dashboard-list__name-group`, so the
  // name (min-width: 0, ellipsis) truncates around it instead.
  it("renders the outside-filter badge as a real sibling of the dashboard name, not a pseudo-element", () => {
    renderWithStore(<DashboardList />, {
      dashboards: {
        items: [
          { id: "dashboard-1", name: "Operations", meta: defaultMeta },
          { id: "dashboard-2", name: "Executive", meta: defaultMeta },
        ],
        selectedDashboardId: "dashboard-1",
        status: "succeeded",
      },
      panels: { items: [] },
    });

    fireEvent.change(screen.getByLabelText("Filter dashboards by name"), {
      target: { value: "exec" },
    });

    const operationsButton = screen.getByRole("button", { name: "Operations" });
    const nameGroup = operationsButton.querySelector(".dashboard-list__name-group");
    expect(nameGroup).not.toBeNull();
    const badge = nameGroup?.querySelector(".dashboard-list__pinned-badge");
    expect(badge).toHaveTextContent("active");
    // A real sibling, not a pseudo-element: it's an actual DOM node alongside
    // `.dashboard-list__name` rather than CSS-generated content.
    expect(badge?.previousElementSibling).toHaveClass("dashboard-list__name");
  });

  // F-031 — Rename/Duplicate/Delete used to dispatch and never check the
  // result, so a rejected request left the UI looking like nothing happened.
  describe("F-031: dashboard action failures are surfaced, not swallowed", () => {
    function renderTwoDashboards() {
      return renderWithStore(<DashboardList />, {
        dashboards: {
          items: [
            { id: "dashboard-1", name: "Operations", meta: defaultMeta },
            { id: "dashboard-2", name: "Executive", meta: defaultMeta },
          ],
          selectedDashboardId: "dashboard-1",
          status: "succeeded",
        },
        panels: { items: [] },
      });
    }

    it("keeps the row in edit mode and shows an error when rename is rejected", async () => {
      renameDashboardMock.mockRejectedValue(new Error("network down"));
      renderTwoDashboards();

      openActionsMenu("Operations");
      fireEvent.click(screen.getByRole("menuitem", { name: "Rename" }));

      const input = screen.getByLabelText("Dashboard name");
      fireEvent.change(input, { target: { value: "Ops Renamed" } });
      fireEvent.keyDown(input, { key: "Enter" });

      await waitFor(() => expect(renameDashboardMock).toHaveBeenCalled());
      // The rename input is still present (not silently closed) and the
      // failure is visible next to it.
      await waitFor(() =>
        expect(screen.getByText("Failed to rename dashboard.")).toBeInTheDocument(),
      );
      // Rename stays in edit mode on failure (matches SidebarItemList's
      // contract) rather than silently closing as if it had saved.
      expect(screen.getByLabelText("Dashboard name")).toHaveValue("Ops Renamed");
    });

    it("keeps the confirm row open and shows an error when delete is rejected", async () => {
      deleteDashboardMock.mockRejectedValue(new Error("network down"));
      renderTwoDashboards();

      openActionsMenu("Operations");
      fireEvent.click(screen.getByRole("menuitem", { name: "Delete" }));
      fireEvent.click(screen.getByRole("button", { name: "Confirm" }));

      await waitFor(() => expect(deleteDashboardMock).toHaveBeenCalledWith("dashboard-1"));
      await waitFor(() =>
        expect(screen.getByText("Failed to delete dashboard.")).toBeInTheDocument(),
      );
      // The dashboard was not removed and the confirm row is still open.
      expect(screen.getByRole("button", { name: "Operations" })).toBeInTheDocument();
      expect(screen.getByRole("button", { name: "Confirm" })).toBeInTheDocument();
    });

    it("shows an inline error when duplicate is rejected", async () => {
      duplicateDashboardMock.mockRejectedValue(new Error("network down"));
      renderTwoDashboards();

      openActionsMenu("Operations");
      fireEvent.click(screen.getByRole("menuitem", { name: "Duplicate" }));

      await waitFor(() => expect(duplicateDashboardMock).toHaveBeenCalledWith("dashboard-1"));
      await waitFor(() =>
        expect(screen.getByText("Failed to duplicate dashboard.")).toBeInTheDocument(),
      );
    });

    // HEL-706 — `ActionsMenu` closes itself on any item's `onClick` before
    // that `onClick` runs, so a genuine double-activation here is "activate
    // Duplicate, reopen the menu, activate Duplicate again", not two clicks
    // on the same still-open item.
    describe("HEL-706 duplicate re-entry guard", () => {
      function deferredDuplicate() {
        let resolve!: () => void;
        let reject!: (reason?: unknown) => void;
        const promise = new Promise<void>((res, rej) => {
          resolve = res;
          reject = rej;
        });
        duplicateDashboardMock.mockReturnValue(promise as never);
        return { resolve, reject };
      }

      it("reopening the menu and activating Duplicate again while the first request is pending dispatches only once", async () => {
        deferredDuplicate();
        renderTwoDashboards();

        openActionsMenu("Operations");
        fireEvent.click(screen.getByRole("menuitem", { name: "Duplicate" }));
        await waitFor(() => expect(duplicateDashboardMock).toHaveBeenCalledTimes(1));

        openActionsMenu("Operations");
        fireEvent.click(screen.getByRole("menuitem", { name: "Duplicate" }));

        expect(duplicateDashboardMock).toHaveBeenCalledTimes(1);
      });

      it("re-enables Duplicate after the pending request resolves, and a further click issues a new dispatch", async () => {
        const { resolve } = deferredDuplicate();
        renderTwoDashboards();

        openActionsMenu("Operations");
        fireEvent.click(screen.getByRole("menuitem", { name: "Duplicate" }));
        await waitFor(() => expect(duplicateDashboardMock).toHaveBeenCalledTimes(1));

        await act(async () => {
          resolve();
          await Promise.resolve();
          await Promise.resolve();
        });

        deferredDuplicate();
        openActionsMenu("Operations");
        expect(screen.getByRole("menuitem", { name: "Duplicate" })).toBeEnabled();
        fireEvent.click(screen.getByRole("menuitem", { name: "Duplicate" }));
        expect(duplicateDashboardMock).toHaveBeenCalledTimes(2);
      });

      it("re-enables Duplicate after the pending request rejects, and a further click issues a new dispatch", async () => {
        const { reject } = deferredDuplicate();
        renderTwoDashboards();

        openActionsMenu("Operations");
        fireEvent.click(screen.getByRole("menuitem", { name: "Duplicate" }));
        await waitFor(() => expect(duplicateDashboardMock).toHaveBeenCalledTimes(1));

        await act(async () => {
          reject(new Error("network down"));
          await Promise.resolve().catch(() => {});
          await Promise.resolve();
          await Promise.resolve();
        });
        await waitFor(() =>
          expect(screen.getByText("Failed to duplicate dashboard.")).toBeInTheDocument(),
        );

        deferredDuplicate();
        openActionsMenu("Operations");
        expect(screen.getByRole("menuitem", { name: "Duplicate" })).toBeEnabled();
        fireEvent.click(screen.getByRole("menuitem", { name: "Duplicate" }));
        expect(duplicateDashboardMock).toHaveBeenCalledTimes(2);
      });
    });
  });

  // HEL-1575: middle-click and Cmd/Ctrl-click open a background tab; a plain click selects as before.
  describe("open in a background tab", () => {
    function renderThree() {
      return renderWithStore(<DashboardList />, {
        dashboards: {
          items: [
            { id: "a", name: "Alpha", meta: defaultMeta },
            { id: "b", name: "Beta", meta: defaultMeta },
            { id: "c", name: "Gamma", meta: defaultMeta },
          ],
          status: "succeeded",
          selectedDashboardId: "a",
        },
        panels: { items: [] },
      });
    }
    const tabIds = (store: ReturnType<typeof renderThree>["store"]) =>
      store.getState().dashboardTabs.tabs.map((t: { id: string }) => t.id);

    it("opens a Ctrl-clicked dashboard after the active tab without selecting it", () => {
      const { store } = renderThree();
      store.dispatch({
        type: "dashboardTabs/tabsHydrated",
        payload: {
          tabs: [{ id: "a", lastViewedAt: null, ownWriteAt: null }],
          activeId: "a",
          persist: false,
        },
      });
      fireEvent.click(screen.getByRole("button", { name: "Beta" }), { ctrlKey: true });
      expect(tabIds(store)).toEqual(["a", "b"]);
      expect(store.getState().dashboards.selectedDashboardId).toBe("a");
      expect(store.getState().dashboardTabs.activeId).toBe("a");
    });

    it("opens a meta-clicked dashboard the same way", () => {
      const { store } = renderThree();
      store.dispatch({
        type: "dashboardTabs/tabsHydrated",
        payload: {
          tabs: [{ id: "a", lastViewedAt: null, ownWriteAt: null }],
          activeId: "a",
          persist: false,
        },
      });
      fireEvent.click(screen.getByRole("button", { name: "Gamma" }), { metaKey: true });
      expect(tabIds(store)).toEqual(["a", "c"]);
      expect(store.getState().dashboards.selectedDashboardId).toBe("a");
    });

    it("opens a middle-clicked dashboard and does nothing when it is already open", () => {
      const { store } = renderThree();
      store.dispatch({
        type: "dashboardTabs/tabsHydrated",
        payload: {
          tabs: [{ id: "a", lastViewedAt: null, ownWriteAt: null }],
          activeId: "a",
          persist: false,
        },
      });
      const beta = screen.getByRole("button", { name: "Beta" });
      fireEvent(beta, new MouseEvent("auxclick", { bubbles: true, button: 1 }));
      fireEvent(beta, new MouseEvent("auxclick", { bubbles: true, button: 1 }));
      expect(tabIds(store)).toEqual(["a", "b"]);
      expect(store.getState().dashboards.selectedDashboardId).toBe("a");
    });

    it("selects on a plain click", () => {
      const { store } = renderThree();
      fireEvent.click(screen.getByRole("button", { name: "Beta" }));
      expect(store.getState().dashboards.selectedDashboardId).toBe("b");
    });
  });
});
