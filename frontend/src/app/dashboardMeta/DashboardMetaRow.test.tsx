import { act, fireEvent, screen, within } from "@testing-library/react";
import { useDashboardMeta } from "../../features/panels/hooks/useDashboardMeta";
import { fetchPanels } from "../../features/panels/state/panelThunks";
import { setDesktopGridDashboardId } from "../../features/layout/state/layoutHistorySlice";
import { resetUseNowForTests } from "../../hooks/useNow";
import { renderWithStore } from "../../test/renderWithStore";
import { DashboardMetaRow } from "./DashboardMetaRow";
import { useMetaRowTier } from "./useMetaRowTier";
import { baseMeta, layoutA, panels, ShareProbe } from "../test/DashboardMetaRowFixtures";

// The hook's own network behaviour is covered by `useDashboardMeta.test.tsx`; here it returns facts.
jest.mock("../../features/panels/hooks/useDashboardMeta", () =>
  require("../test/DashboardMetaRowMockFactories").useDashboardMetaMock(),
);
jest.mock("./useMetaRowTier", () =>
  require("../test/DashboardMetaRowMockFactories").useMetaRowTierMock(),
);

const metaMock = jest.mocked(useDashboardMeta);
const tierMock = jest.mocked(useMetaRowTier);

function setup(opts: { selected?: boolean; stack?: boolean } = {}) {
  const selected = opts.selected ?? true;
  const onOpenAsk = jest.fn();
  const onOpenRefinement = jest.fn();
  const onOpenQuickLauncher = jest.fn();
  const ctx = renderWithStore(
    <>
      <DashboardMetaRow
        onOpenAsk={onOpenAsk}
        onOpenRefinement={onOpenRefinement}
        onOpenQuickLauncher={onOpenQuickLauncher}
        setDraftAppearance={jest.fn()}
      />
      <ShareProbe />
    </>,
    {
      dashboards: {
        items: [{ id: "d1", name: "Quarterly Revenue", layout: layoutA }],
        selectedDashboardId: selected ? "d1" : null,
      },
    },
    "/dashboards",
  );
  act(() => {
    ctx.store.dispatch(fetchPanels.pending("r", "d1"));
    ctx.store.dispatch(fetchPanels.fulfilled(panels, "r", "d1"));
    // The desktop (movable) grid is on screen; the stack below `sm` is covered by its own test.
    if (opts.stack !== true) ctx.store.dispatch(setDesktopGridDashboardId("d1"));
  });
  return { ...ctx, onOpenAsk, onOpenRefinement, onOpenQuickLauncher };
}

const group = () => screen.getByRole("group", { name: "Dashboard actions" });

beforeEach(() => {
  resetUseNowForTests();
  metaMock.mockReturnValue(baseMeta);
  tierMock.mockReturnValue(0);
});

describe("DashboardMetaRow facts (HEL-1576)", () => {
  it("is the command bar's slot: a header carrying the shared chrome class", () => {
    setup();
    const header = screen.getByRole("banner");
    expect(header).toHaveClass("app-command-bar", "app-command-bar--dashboard-meta");
  });

  it("states the panel count, singular and plural, and shows no heading and no dashboard name", () => {
    metaMock.mockReturnValue({ ...baseMeta, panelCount: 1 });
    const { container, rerender } = setup();
    expect(screen.getByText("1 panel")).toBeInTheDocument();
    expect(screen.queryByRole("heading")).not.toBeInTheDocument();
    expect(container).not.toHaveTextContent("Quarterly Revenue");
    metaMock.mockReturnValue({ ...baseMeta, panelCount: 4 });
    rerender(<></>);
  });

  it("shows 'refreshed <ago>' with a success dot and the absolute time in a <time> element", () => {
    metaMock.mockReturnValue({
      ...baseMeta,
      refreshState: "ran",
      refreshedAt: new Date(Date.now() - 9 * 3600_000).toISOString(),
      refreshIntent: "success",
    });
    const { container } = setup();
    expect(screen.getByText(/^refreshed 9 hours ago$/)).toBeInTheDocument();
    const time = container.querySelector("time");
    expect(time).toHaveAttribute("dateTime");
    expect(time).toHaveAttribute("title");
    expect(container.querySelector(".dashboard-meta-row__dot--success")).toHaveAttribute(
      "aria-hidden",
      "true",
    );
  });

  it("a failed latest run reads 'last run failed <ago>' with a danger dot", () => {
    metaMock.mockReturnValue({
      ...baseMeta,
      refreshState: "ran",
      refreshedAt: new Date(Date.now() - 2 * 3600_000).toISOString(),
      refreshIntent: "danger",
    });
    const { container } = setup();
    expect(screen.getByText(/^last run failed 2 hours ago$/)).toBeInTheDocument();
    expect(container.querySelector(".dashboard-meta-row__dot--danger")).not.toBeNull();
  });

  it("never-run pipelines read 'not refreshed yet' with no dot; unknown omits the item", () => {
    metaMock.mockReturnValue({ ...baseMeta, refreshState: "never" });
    const { container, unmount } = setup();
    expect(screen.getByText("not refreshed yet")).toBeInTheDocument();
    expect(container.querySelector(".dashboard-meta-row__dot")).toBeNull();
    unmount();
    metaMock.mockReturnValue(baseMeta);
    setup();
    expect(screen.queryByText(/refreshed/)).not.toBeInTheDocument();
  });

  it.each([
    [{ sources: ["Orders"], moreSources: 0 }, "source · Orders"],
    [{ sources: ["Orders", "Users"], moreSources: 0 }, "sources · Orders, Users"],
    [{ sources: ["Orders", "Users"], moreSources: 3 }, "sources · Orders, Users +3"],
  ])("sources %j read %s", (sources, text) => {
    metaMock.mockReturnValue({ ...baseMeta, ...sources });
    setup();
    expect(screen.getByText(text)).toBeInTheDocument();
  });

  it("the narrowest tier keeps only the panel count", () => {
    tierMock.mockReturnValue(3);
    metaMock.mockReturnValue({
      ...baseMeta,
      refreshState: "never",
      sources: ["Orders"],
      moreSources: 0,
    });
    setup();
    expect(screen.getByText("3 panels")).toBeInTheDocument();
    expect(screen.queryByText("not refreshed yet")).not.toBeInTheDocument();
    expect(screen.queryByText(/source/)).not.toBeInTheDocument();
  });
});

describe("DashboardMetaRow actions (HEL-1576)", () => {
  it("renders Edit layout, Share and the one primary Add panel in a labelled group", () => {
    setup();
    const g = within(group());
    expect(g.getByRole("button", { name: "Edit layout" })).toHaveAttribute("aria-pressed", "false");
    expect(g.getByRole("button", { name: "Share dashboard" })).toBeInTheDocument();
    const add = g.getByRole("button", { name: "Add panel" });
    expect(add).toHaveClass("cmd-btn--primary");
    expect(document.querySelectorAll(".cmd-btn--primary")).toHaveLength(1);
  });

  it("Add panel opens the panel creation flow", () => {
    const { store } = setup();
    fireEvent.click(screen.getByRole("button", { name: "Add panel" }));
    expect(store.getState().panels.panelCreationModalOpen).toBe(true);
  });

  it("Share opens the share dialog for the selected dashboard", () => {
    setup();
    fireEvent.click(screen.getByRole("button", { name: "Share dashboard" }));
    expect(screen.getByTestId("share-target")).toHaveTextContent("Quarterly Revenue");
  });

  it("the assistant button and the kebab's Refine with AI call their handlers", () => {
    const { onOpenQuickLauncher, onOpenRefinement } = setup();
    fireEvent.click(screen.getByRole("button", { name: "Open assistant" }));
    expect(onOpenQuickLauncher).toHaveBeenCalledTimes(1);
    fireEvent.click(screen.getByRole("button", { name: "Dashboard actions" }));
    fireEvent.click(screen.getByRole("menuitem", { name: "Refine with AI" }));
    expect(onOpenRefinement).toHaveBeenCalledTimes(1);
  });

  it("below the desktop grid (the read-only stack) Edit layout is not offered, but the other actions are", () => {
    setup({ stack: true });
    expect(screen.queryByRole("button", { name: "Edit layout" })).not.toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Share dashboard" })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Add panel" })).toBeInTheDocument();
  });

  it("no dashboard selected: no facts, no dashboard actions, the assistant button stays", () => {
    setup({ selected: false });
    expect(screen.queryByRole("group", { name: "Dashboard actions" })).not.toBeInTheDocument();
    expect(screen.queryByText(/panels?$/)).not.toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Open assistant" })).toBeInTheDocument();
    expect(screen.getByRole("banner")).toBeInTheDocument();
  });
});
