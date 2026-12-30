import { act, fireEvent, screen } from "@testing-library/react";
import { useDashboardMeta } from "../../features/panels/hooks/useDashboardMeta";
import { fetchDashboardPanelStatus } from "../../features/panels/services/panelStatusService";
import { resetPanelStatusStoreForTests } from "../../features/panels/state/panelStatusStore";
import { resetUseNowForTests } from "../../hooks/useNow";
import { makeOutputPanel } from "../../test/panelFixtures";
import { renderWithStore } from "../../test/renderWithStore";
import {
  PhoneDashboardRefreshProvider,
  PullRefreshContext,
  type PullRefreshRegistry,
} from "../../features/panels/ui/grid/pullRefreshRegistry";
import { useContext, useEffect } from "react";
import { DashboardRefreshLine } from "./DashboardRefreshLine";
import { baseMeta, nineHoursAgo, renderLine } from "../test/DashboardRefreshLineFixtures";

// HEL-1786: a panel on a dashboard the caller does not own polls the dashboard panel-status route; no network in a unit test.
jest.mock("../../features/panels/services/panelStatusService", () =>
  require("../test/DashboardRefreshLineMockFactories").panelStatusServiceMock(),
);

// The hook's own network behaviour is covered by `useDashboardMeta.test.tsx`; here it returns facts.
jest.mock("../../features/panels/hooks/useDashboardMeta", () =>
  require("../test/DashboardRefreshLineMockFactories").useDashboardMetaMock(),
);
const metaMock = jest.mocked(useDashboardMeta);

beforeEach(() => {
  resetUseNowForTests();
  metaMock.mockReturnValue(baseMeta);
});

// HEL-1681: the "Refresh dashboard" button. Each guard carries its recorded red mutation in the comment above it.
describe("DashboardRefreshLine refresh button (HEL-1681)", () => {
  const held: { current: PullRefreshRegistry | null } = { current: null };
  function Spy() {
    const found = useContext(PullRefreshContext);
    useEffect(() => {
      held.current = found;
    });
    return null;
  }
  function renderWithProvider() {
    return renderWithStore(
      <PhoneDashboardRefreshProvider>
        <Spy />
        <DashboardRefreshLine />
      </PhoneDashboardRefreshProvider>,
      {
        dashboards: { items: [{ id: "d1", name: "Ops" }], selectedDashboardId: "d1" },
        panels: {
          items: [makeOutputPanel({ id: "p1", dashboardId: "d1", config: { outputId: "o1" } })],
          loadedDashboardId: "d1",
          status: "succeeded",
        },
      } as never,
      "/dashboards",
    );
  }
  const button = () => screen.queryByRole("button", { name: "Refresh dashboard" });
  const entry = () => ({ refresh: jest.fn(), isRefreshing: false });

  beforeEach(() => {
    metaMock.mockReturnValue({ ...baseMeta, refreshState: "never" });
  });

  // mutation: render the button unconditionally -> red
  it("renders no button until an output-bound panel is registered, and again none once it unmounts", () => {
    renderWithProvider();
    expect(button()).toBeNull();
    let off = () => {};
    act(() => {
      off = held.current!.register("p1", entry());
    });
    expect(button()).not.toBeNull();
    act(() => off());
    expect(button()).toBeNull();
  });

  // mutation: drop the title or the aria-label -> red
  it("is an icon-only button with both an accessible name and a tooltip", () => {
    renderWithProvider();
    act(() => {
      held.current!.register("p1", entry());
    });
    expect(button()).toHaveAttribute("title", "Refresh dashboard");
    expect(button()).toHaveAttribute("type", "button");
    expect(button()).not.toHaveAttribute("aria-disabled");
  });

  // mutation: call start with source "pull", or call each refresh twice -> red
  it("a click starts one button round: each registered refresh once", () => {
    renderWithProvider();
    const e = entry();
    act(() => {
      held.current!.register("p1", e);
    });
    const starts = jest.spyOn(held.current!, "start");
    fireEvent.click(button()!);
    expect(starts).toHaveBeenCalledWith("button");
    expect(e.refresh).toHaveBeenCalledTimes(1);
  });

  // mutation: use `disabled` instead of aria-disabled (focus lost), or ignore busy -> red
  it("shows a busy cue with aria-disabled while a round runs, keeps focus, and a second activation does nothing", () => {
    renderWithProvider();
    const e = entry();
    act(() => {
      held.current!.register("p1", e);
    });
    act(() => button()!.focus());
    fireEvent.click(button()!);
    expect(button()).toHaveAttribute("aria-disabled", "true");
    expect(button()!.querySelector(".ui-spinner")).not.toBeNull();
    expect(button()).toHaveFocus();
    fireEvent.click(button()!);
    fireEvent.click(button()!);
    expect(e.refresh).toHaveBeenCalledTimes(1);
    act(() => {
      held.current!.setRefreshing("p1", true);
      held.current!.setRefreshing("p1", false);
    });
    expect(button()).not.toHaveAttribute("aria-disabled");
    expect(button()!.querySelector(".ui-spinner")).toBeNull();
  });

  // mutation: aria-hide the whole reserved line again -> red
  it("keeps the button exposed in the reserved (no facts yet) state", () => {
    metaMock.mockReturnValue(baseMeta);
    renderWithProvider();
    act(() => {
      held.current!.register("p1", entry());
    });
    expect(document.querySelector(".dashboard-refresh-line")).toHaveAttribute(
      "data-reserved",
      "true",
    );
    expect(button()).not.toBeNull();
  });

  it("renders no button with no provider above", () => {
    renderLine();
    expect(button()).toBeNull();
  });
});

// HEL-1773 D6, updated by HEL-1786: the owner's refreshed line reads Output metadata and pipeline summaries (Output and
// pipeline routes), which a dashboard the caller does not own cannot. The owner hook is therefore given no panels (it makes no
// request), and the line is fed by the dashboard panel-status route instead (`DashboardFreshness.shared.test.tsx` covers the
// rendered fact). Here the status never arrives, so there is nothing to show and no text is reserved without pipeline-fed panels.
describe("DashboardRefreshLine on a shared dashboard (HEL-1773, HEL-1786)", () => {
  it.each(["viewer", "editor"] as const)(
    "renders no fact for a %s while the status is unknown and asks the owner hook for no panels",
    (role) => {
      metaMock.mockReset();
      metaMock.mockReturnValue({
        ...baseMeta,
        refreshState: "ran",
        refreshedAt: nineHoursAgo(),
        refreshIntent: "success",
      });
      const { container } = renderWithStore(
        <DashboardRefreshLine />,
        {
          dashboards: {
            items: [{ id: "d1", name: "Ops", accessRole: role, ownerId: "other" }],
            selectedDashboardId: "d1",
          },
        },
        "/dashboards",
      );
      // The owner hook's (mocked) facts are never shown to a non-owner.
      // HEL-1782: a viewer's line still renders (it carries "View only"), but with no refresh fact in it.
      const line = container.querySelector(".dashboard-refresh-line");
      if (role === "viewer") {
        expect(line?.textContent).toBe("View only");
      } else {
        expect(line).toBeNull();
      }
      expect(metaMock).toHaveBeenLastCalledWith("d1", []);
    },
  );
});

// The refreshed text arriving must not replace the button: a replaced button drops keyboard focus and loses a press
// that began on the old element. Jsdom does not turn Enter into a click, so the click goes to whatever holds focus.
describe("DashboardRefreshLine refresh button while the line's text arrives", () => {
  const registry: { current: PullRefreshRegistry | null } = { current: null };
  function Spy() {
    const found = useContext(PullRefreshContext);
    useEffect(() => {
      registry.current = found;
    });
    return null;
  }
  const line = () => (
    <PhoneDashboardRefreshProvider>
      <Spy />
      <DashboardRefreshLine />
    </PhoneDashboardRefreshProvider>
  );
  const button = () => screen.getByRole("button", { name: "Refresh dashboard" });

  async function focusThenFill(accessRole: "owner" | "viewer", fill: () => Promise<void> | void) {
    const view = renderWithStore(
      line(),
      {
        dashboards: {
          items: [{ id: "d1", name: "Ops", accessRole }],
          selectedDashboardId: "d1",
        },
        panels: {
          items: [makeOutputPanel({ id: "p1", dashboardId: "d1", config: { outputId: "o1" } })],
          loadedDashboardId: "d1",
          status: "succeeded",
        },
      } as never,
      "/dashboards",
    );
    const refresh = jest.fn();
    act(() => {
      registry.current!.register("p1", { refresh, isRefreshing: false });
    });
    const before = button();
    act(() => before.focus());
    expect(view.container.querySelector(".dashboard-refresh-line time")).toBeNull();
    await act(async () => {
      await fill();
      view.rerender(line());
    });
    expect(view.container.querySelector(".dashboard-refresh-line time")).not.toBeNull();
    expect(button()).toBe(before);
    expect(before).toHaveFocus();
    fireEvent.click(document.activeElement!);
    expect(refresh).toHaveBeenCalledTimes(1);
  }

  it("keeps the owner's button, and its focus, when the refreshed text arrives", async () => {
    await focusThenFill("owner", () => {
      metaMock.mockReturnValue({
        ...baseMeta,
        refreshState: "ran",
        refreshedAt: nineHoursAgo(),
        refreshIntent: "success",
      });
    });
  });

  it("keeps a viewer's button, and its focus, when the refreshed text arrives", async () => {
    resetPanelStatusStoreForTests();
    let arrive = () => {};
    jest.mocked(fetchDashboardPanelStatus).mockReturnValueOnce(
      new Promise((resolve) => {
        arrive = () =>
          resolve({
            items: [
              {
                panelId: "p1",
                lastRunAt: nineHoursAgo(),
                runStatus: "succeeded",
                dataUpdatedAt: nineHoursAgo(),
                invalid: false,
              },
            ],
            sources: [],
          });
      }),
    );
    await focusThenFill("viewer", () => arrive());
    resetPanelStatusStoreForTests();
  });
});
