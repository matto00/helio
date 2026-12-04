import { act, fireEvent, screen } from "@testing-library/react";
import { useDashboardMeta } from "../../features/panels/hooks/useDashboardMeta";
import { fetchPanels } from "../../features/panels/state/panelThunks";
import { setDesktopGridDashboardId } from "../../features/layout/state/layoutHistorySlice";
import { resetUseNowForTests } from "../../hooks/useNow";
import { renderWithStore } from "../../test/renderWithStore";
import { DashboardMetaRow } from "./DashboardMetaRow";
import { useMetaRowTier } from "./useMetaRowTier";
import {
  baseMeta,
  layoutA,
  panels,
  ShareProbe,
  editToggle,
} from "../test/DashboardMetaRowFixtures";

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

beforeEach(() => {
  resetUseNowForTests();
  metaMock.mockReturnValue(baseMeta);
  tierMock.mockReturnValue(0);
});

describe("DashboardMetaRow narrow-width ladder (HEL-1576 D3)", () => {
  it("tier 1: Edit layout and Share are icon-only but keep their accessible names and titles", () => {
    tierMock.mockReturnValue(1);
    setup();
    const edit = screen.getByRole("button", { name: "Edit layout" });
    expect(edit).toHaveTextContent("");
    expect(edit).toHaveAttribute("title", "Edit layout");
    const share = screen.getByRole("button", { name: "Share dashboard" });
    expect(share).toHaveTextContent("");
    expect(screen.getByRole("button", { name: "Add panel" })).toHaveTextContent("Add panel");
  });

  it("tier 1 in edit mode: Undo, Redo and Tidy are icon-only", () => {
    tierMock.mockReturnValue(1);
    setup();
    fireEvent.click(editToggle());
    for (const name of ["Undo layout change", "Redo layout change", "Tidy layout"]) {
      expect(screen.getByRole("button", { name })).toHaveTextContent("");
    }
  });

  it.each([2, 3] as const)(
    "tier %i with no dashboard selected: the assistant button is still rendered",
    (tier) => {
      tierMock.mockReturnValue(tier);
      const { onOpenQuickLauncher } = setup({ selected: false });
      fireEvent.click(screen.getByRole("button", { name: "Open assistant" }));
      expect(onOpenQuickLauncher).toHaveBeenCalledTimes(1);
    },
  );

  it("tier 2: closing the share dialog returns focus to the kebab trigger, not the body", () => {
    jest.useFakeTimers();
    tierMock.mockReturnValue(2);
    setup();
    fireEvent.click(screen.getByRole("button", { name: "Dashboard actions" }));
    fireEvent.click(screen.getByRole("menuitem", { name: "Share dashboard" }));
    expect(screen.getByTestId("share-target")).toHaveTextContent("Quarterly Revenue");
    act(() => {
      fireEvent.click(screen.getByTestId("close-share"));
      jest.advanceTimersByTime(10);
    });
    expect(screen.getByRole("button", { name: "Dashboard actions" })).toHaveFocus();
    jest.useRealTimers();
  });

  it("tier 2: Share and the assistant move into the kebab, with the same handlers and names", () => {
    tierMock.mockReturnValue(2);
    const { onOpenQuickLauncher } = setup();
    expect(screen.queryByRole("button", { name: "Share dashboard" })).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Open assistant" })).not.toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: "Dashboard actions" }));
    fireEvent.click(screen.getByRole("menuitem", { name: "Share dashboard" }));
    expect(screen.getByTestId("share-target")).toHaveTextContent("Quarterly Revenue");
    fireEvent.click(screen.getByRole("button", { name: "Dashboard actions" }));
    fireEvent.click(screen.getByRole("menuitem", { name: "Open assistant" }));
    expect(onOpenQuickLauncher).toHaveBeenCalledTimes(1);
    expect(screen.getByRole("button", { name: "Add panel" })).toHaveTextContent("Add panel");
  });
});

describe("DashboardMetaRow Ask (HEL-1746 D3)", () => {
  it.each([0, 1] as const)(
    "tier %i: a secondary icon-only Ask button sits immediately before the assistant button",
    (tier) => {
      tierMock.mockReturnValue(tier);
      const { onOpenAsk } = setup();
      const ask = screen.getByRole("button", { name: "Ask about this dashboard" });
      expect(ask).toHaveTextContent("");
      expect(ask).toHaveAttribute("title", "Ask about this dashboard");
      expect(ask.className).not.toMatch(/primary/);
      expect(ask.nextElementSibling).toBe(screen.getByRole("button", { name: "Open assistant" }));
      fireEvent.click(ask);
      // Always-mounted opener: Modal's own focus return suffices, so no restore selector is given.
      expect(onOpenAsk).toHaveBeenCalledWith();
    },
  );

  it("Add panel stays the one accent control", () => {
    setup();
    const accent = Array.from(document.querySelectorAll("button")).filter((b) =>
      /cmd-btn--primary/.test(b.className),
    );
    expect(accent.map((b) => b.textContent)).toEqual([expect.stringContaining("Add panel")]);
  });

  it("tier 2: Ask moves into the kebab with the assistant, and opens with the kebab trigger as the focus-restore target", () => {
    tierMock.mockReturnValue(2);
    const { onOpenAsk } = setup();
    expect(
      screen.queryByRole("button", { name: "Ask about this dashboard" }),
    ).not.toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: "Dashboard actions" }));
    fireEvent.click(screen.getByRole("menuitem", { name: "Ask about this dashboard" }));
    expect(onOpenAsk).toHaveBeenCalledTimes(1);
    const selector = onOpenAsk.mock.calls[0][0] as string;
    expect(selector).toBe('.dashboard-meta-row button[aria-label="Dashboard actions"]');
    expect(document.querySelector(selector)).toBe(
      screen.getByRole("button", { name: "Dashboard actions" }),
    );
  });

  it("renders no Ask control when no dashboard is selected", () => {
    setup({ selected: false });
    expect(
      screen.queryByRole("button", { name: "Ask about this dashboard" }),
    ).not.toBeInTheDocument();
  });
});
