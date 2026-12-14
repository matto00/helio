// HEL-2121: when the selected dashboard's panel list failed to load, the meta row must not claim a panel count ("0 panels"
// reads as an empty dashboard). A successfully loaded empty dashboard still reads "0 panels"; the loading frame is unchanged.
import { act, screen } from "@testing-library/react";

import { setSelectedDashboardId } from "../../features/dashboards/state/dashboardsSlice";
import { fetchDashboardPanelStatus } from "../../features/panels/services/panelStatusService";
import { resetPanelStatusStoreForTests } from "../../features/panels/state/panelStatusStore";
import { fetchPanels } from "../../features/panels/state/panelThunks";
import { resetUseNowForTests } from "../../hooks/useNow";
import { makeTextPanel } from "../../test/panelFixtures";
import { renderWithStore } from "../../test/renderWithStore";
import { DashboardMetaRow } from "./DashboardMetaRow";
import { useMetaRowTier } from "./useMetaRowTier";

jest.mock("../../features/panels/services/panelStatusService");
jest.mock("./useMetaRowTier", () => ({
  ...jest.requireActual("./useMetaRowTier"),
  useMetaRowTier: jest.fn(() => 0),
}));

const statusMock = jest.mocked(fetchDashboardPanelStatus);
const tierMock = jest.mocked(useMetaRowTier);
const COUNT = /\d+ panels?/;
const factsEl = () => document.querySelector(".dashboard-meta-row__facts");

function setup(opts: { accessRole?: "owner" | "viewer"; id?: string; extraId?: string } = {}) {
  const accessRole = opts.accessRole ?? "owner";
  const id = opts.id ?? "d1";
  const items = [id, ...(opts.extraId ? [opts.extraId] : [])].map((dashId) => ({
    id: dashId,
    name: `Board ${dashId}`,
    accessRole,
    ownerId: accessRole === "owner" ? "me" : "other",
  }));
  return renderWithStore(
    <DashboardMetaRow onOpenRefinement={jest.fn()} setDraftAppearance={jest.fn()} />,
    {
      auth: { status: "authenticated", currentUser: { id: "me" } as never },
      dashboards: { items, selectedDashboardId: id },
    },
    "/dashboards",
  );
}

function fail(ctx: ReturnType<typeof setup>, id: string) {
  act(() => {
    ctx.store.dispatch(fetchPanels.pending("r", id));
    ctx.store.dispatch(fetchPanels.rejected(new Error("boom"), "r", id));
  });
}

beforeEach(() => {
  jest.clearAllMocks();
  resetUseNowForTests();
  resetPanelStatusStoreForTests();
  tierMock.mockReturnValue(0);
  statusMock.mockReturnValue(new Promise(() => {}));
});

describe("DashboardMetaRow panel-list load states (HEL-2121)", () => {
  it.each([0, 3] as const)("claims no panel count after a failed list (tier %i)", (tier) => {
    tierMock.mockReturnValue(tier);
    const ctx = setup();
    fail(ctx, "d1");
    expect(ctx.store.getState().panels.status).toBe("failed");
    expect(screen.queryByText(COUNT)).toBeNull();
    expect(factsEl()?.textContent ?? "").not.toMatch(COUNT);
    expect(factsEl()?.getAttribute("title") ?? "").not.toMatch(COUNT);
  });

  it("a viewer keeps View only and the refresh fact after a failed list, with no count", async () => {
    statusMock.mockResolvedValue({
      items: [
        {
          panelId: "p1",
          lastRunAt: new Date(Date.now() - 9 * 3600_000).toISOString(),
          runStatus: "succeeded",
          dataUpdatedAt: new Date(Date.now() - 9 * 3600_000).toISOString(),
          invalid: false,
        },
      ],
      sources: [],
    });
    const ctx = setup({ accessRole: "viewer", id: "d-viewer-fail" });
    fail(ctx, "d-viewer-fail");
    expect(await screen.findByText(/^refreshed 9 hours ago$/)).toBeInTheDocument();
    expect(screen.getByText("View only")).toBeInTheDocument();
    expect(screen.queryByText(COUNT)).toBeNull();
    expect(factsEl()?.getAttribute("title") ?? "").not.toMatch(COUNT);
  });

  it("still reads 0 panels for a dashboard whose list loaded empty", () => {
    const ctx = setup();
    act(() => {
      ctx.store.dispatch(fetchPanels.pending("r", "d1"));
      ctx.store.dispatch(fetchPanels.fulfilled([], "r", "d1"));
    });
    expect(screen.getByText("0 panels")).toBeInTheDocument();
    expect(factsEl()?.getAttribute("title")).toBe("0 panels");
  });

  it("renders the loading frame as before (pinned)", () => {
    const ctx = setup();
    act(() => {
      ctx.store.dispatch(fetchPanels.pending("r", "d1"));
    });
    expect(screen.getByText("0 panels")).toBeInTheDocument();
  });

  it("reads the new count after a failure followed by a successful retry", () => {
    const ctx = setup();
    fail(ctx, "d1");
    expect(screen.queryByText(COUNT)).toBeNull();
    const panels = ["a", "b", "c"].map((pid) => makeTextPanel({ id: pid, dashboardId: "d1" }));
    act(() => {
      ctx.store.dispatch(fetchPanels.pending("r2", "d1"));
      ctx.store.dispatch(fetchPanels.fulfilled(panels, "r2", "d1"));
    });
    expect(screen.getByText("3 panels")).toBeInTheDocument();
  });

  it("A's failure does not hide B's count in the frame before B's fetch is dispatched", () => {
    const ctx = setup({ id: "dA", extraId: "dB" });
    fail(ctx, "dA");
    expect(screen.queryByText(COUNT)).toBeNull();
    act(() => {
      ctx.store.dispatch(setSelectedDashboardId("dB"));
    });
    expect(screen.getByText("0 panels")).toBeInTheDocument();
  });
});
