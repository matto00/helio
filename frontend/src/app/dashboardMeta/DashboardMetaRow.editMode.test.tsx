import { act, fireEvent, screen } from "@testing-library/react";
import { useDashboardMeta } from "../../features/panels/hooks/useDashboardMeta";
import { fetchPanels } from "../../features/panels/state/panelThunks";
import {
  pushLayoutSnapshot,
  setDesktopGridDashboardId,
} from "../../features/layout/state/layoutHistorySlice";
import type { DashboardLayout } from "../../features/dashboards/types/dashboard";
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

describe("DashboardMetaRow edit mode (HEL-1576)", () => {
  it("Edit layout toggles edit mode for the selected dashboard and reads Done while on", () => {
    const { store } = setup();
    fireEvent.click(editToggle());
    expect(store.getState().layoutHistory.editingLayoutDashboardId).toBe("d1");
    expect(editToggle()).toHaveAttribute("aria-pressed", "true");
    expect(editToggle()).toHaveTextContent("Done");
    fireEvent.click(editToggle());
    expect(store.getState().layoutHistory.editingLayoutDashboardId).toBeNull();
    expect(editToggle()).toHaveTextContent("Edit layout");
  });

  it("Undo, Redo and Tidy layout exist only in edit mode", () => {
    setup();
    for (const name of ["Undo layout change", "Redo layout change", "Tidy layout"]) {
      expect(screen.queryByRole("button", { name })).not.toBeInTheDocument();
    }
    fireEvent.click(editToggle());
    for (const name of ["Undo layout change", "Redo layout change", "Tidy layout"]) {
      expect(screen.getByRole("button", { name })).toBeInTheDocument();
    }
  });

  it("Undo and Redo are disabled per history, titled from the shared shortcut declaration", () => {
    const { store } = setup();
    fireEvent.click(editToggle());
    expect(screen.getByRole("button", { name: "Undo layout change" })).toBeDisabled();
    expect(screen.getByRole("button", { name: "Redo layout change" })).toBeDisabled();
    act(() => void store.dispatch(pushLayoutSnapshot({ dashboardId: "d1", layout: layoutA })));
    const undo = screen.getByRole("button", { name: "Undo layout change" });
    expect(undo).toBeEnabled();
    expect(undo.getAttribute("title")).toMatch(/^Undo layout change \((Ctrl|⌘)\+Z\)$/);
    expect(
      screen.getByRole("button", { name: "Redo layout change" }).getAttribute("title"),
    ).toMatch(/Shift\+Z|⇧\+Z/);
  });

  it("the Undo button and the keyboard shortcut end in the same state", () => {
    const { store } = setup();
    fireEvent.click(editToggle());
    const moved: DashboardLayout = { ...layoutA, lg: [{ panelId: "a", x: 6, y: 0, w: 6, h: 4 }] };
    act(() => {
      store.dispatch(pushLayoutSnapshot({ dashboardId: "d1", layout: moved }));
    });
    fireEvent.click(screen.getByRole("button", { name: "Undo layout change" }));
    expect(store.getState().dashboards.items[0].layout).toEqual(moved);
    fireEvent.click(screen.getByRole("button", { name: "Redo layout change" }));
    expect(store.getState().dashboards.items[0].layout).toEqual(layoutA);
    fireEvent.keyDown(window, { key: "z", ctrlKey: true });
    expect(store.getState().dashboards.items[0].layout).toEqual(moved);
  });

  it("the undo shortcut works with the meta row mounted and the command bar absent, in view mode", () => {
    const { store } = setup();
    const moved: DashboardLayout = { ...layoutA, lg: [{ panelId: "a", x: 6, y: 0, w: 6, h: 4 }] };
    act(() => void store.dispatch(pushLayoutSnapshot({ dashboardId: "d1", layout: moved })));
    fireEvent.keyDown(window, { key: "z", ctrlKey: true });
    expect(store.getState().dashboards.items[0].layout).toEqual(moved);
    fireEvent.keyDown(window, { key: "z", ctrlKey: true, shiftKey: true });
    expect(store.getState().dashboards.items[0].layout).toEqual(layoutA);
  });

  it("Tidy layout is disabled when there is nothing to tidy, and compacts as one undoable entry", () => {
    const { store } = setup();
    fireEvent.click(editToggle());
    const tidy = screen.getByRole("button", { name: "Tidy layout" });
    expect(tidy).toBeEnabled();
    fireEvent.click(tidy);
    expect(store.getState().dashboards.items[0].layout.lg.map((i: { y: number }) => i.y)).toEqual([
      0, 4,
    ]);
    const after = screen.getByRole("button", { name: "Tidy layout" });
    expect(after).toBeDisabled();
    expect(after).toHaveAttribute("title", "Nothing to tidy");
    fireEvent.click(screen.getByRole("button", { name: "Undo layout change" }));
    expect(store.getState().dashboards.items[0].layout).toEqual(layoutA);
  });

  it("after a successful Tidy, keyboard focus moves to Undo (Tidy disables itself)", () => {
    setup();
    fireEvent.click(editToggle());
    const tidy = screen.getByRole("button", { name: "Tidy layout" });
    tidy.focus();
    fireEvent.click(tidy);
    expect(screen.getByRole("button", { name: "Undo layout change" })).toHaveFocus();
  });

  it("Tidy focuses Undo even when Undo was already enabled by an earlier layout change", () => {
    const { store } = setup();
    fireEvent.click(editToggle());
    act(() => void store.dispatch(pushLayoutSnapshot({ dashboardId: "d1", layout: layoutA })));
    expect(screen.getByRole("button", { name: "Undo layout change" })).toBeEnabled();
    const tidy = screen.getByRole("button", { name: "Tidy layout" });
    tidy.focus();
    fireEvent.click(tidy);
    expect(screen.getByRole("button", { name: "Undo layout change" })).toHaveFocus();
  });

  it("a layout change after a Tidy does not move focus", () => {
    const { store } = setup();
    fireEvent.click(editToggle());
    const tidy = screen.getByRole("button", { name: "Tidy layout" });
    tidy.focus();
    fireEvent.click(tidy);
    const redo = screen.getByRole("button", { name: "Redo layout change" });
    const elsewhere = editToggle();
    elsewhere.focus();
    const moved: DashboardLayout = { ...layoutA, lg: [{ panelId: "a", x: 6, y: 0, w: 6, h: 4 }] };
    act(() => void store.dispatch(pushLayoutSnapshot({ dashboardId: "d1", layout: moved })));
    expect(redo).not.toHaveFocus();
    expect(screen.getByRole("button", { name: "Undo layout change" })).not.toHaveFocus();
    expect(elsewhere).toHaveFocus();
  });

  it("Tidy layout is disabled while the dashboard's panels are not loaded", () => {
    const { store } = setup();
    act(() => void store.dispatch(fetchPanels.pending("r2", "other")));
    fireEvent.click(editToggle());
    expect(screen.getByRole("button", { name: "Tidy layout" })).toBeDisabled();
  });
});

describe("DashboardMetaRow Escape (HEL-1576 D4)", () => {
  function editing() {
    const ctx = setup();
    fireEvent.click(editToggle());
    expect(ctx.store.getState().layoutHistory.editingLayoutDashboardId).toBe("d1");
    return ctx;
  }
  const isEditing = (store: ReturnType<typeof setup>["store"]) =>
    store.getState().layoutHistory.editingLayoutDashboardId === "d1";

  it("leaves edit mode", () => {
    const { store } = editing();
    fireEvent.keyDown(document.body, { key: "Escape" });
    expect(isEditing(store)).toBe(false);
  });

  it("does nothing outside edit mode", () => {
    const { store } = setup();
    fireEvent.keyDown(document.body, { key: "Escape" });
    expect(isEditing(store)).toBe(false);
  });

  it("is ignored from an editable element", () => {
    const { store } = editing();
    const input = document.createElement("input");
    document.body.appendChild(input);
    input.focus();
    fireEvent.keyDown(input, { key: "Escape" });
    expect(isEditing(store)).toBe(true);
    input.remove();
  });

  it("is ignored while a menu or popover trigger reports open", () => {
    const { store } = editing();
    fireEvent.click(screen.getByRole("button", { name: "Dashboard actions" }));
    fireEvent.keyDown(document.body, { key: "Escape" });
    // The menu closed (its own handler), edit mode stayed on.
    expect(isEditing(store)).toBe(true);
    fireEvent.keyDown(document.body, { key: "Escape" });
    expect(isEditing(store)).toBe(false);
  });

  it("is ignored while the appearance editor popover is open (its trigger has no aria-haspopup)", () => {
    const { store } = editing();
    fireEvent.click(screen.getByRole("button", { name: "Customize dashboard appearance" }));
    fireEvent.keyDown(document.body, { key: "Escape" });
    expect(isEditing(store)).toBe(true);
  });

  it("is ignored while a dialog is open", () => {
    const { store } = editing();
    const dialog = document.createElement("div");
    dialog.setAttribute("aria-modal", "true");
    document.body.appendChild(dialog);
    fireEvent.keyDown(document.body, { key: "Escape" });
    expect(isEditing(store)).toBe(true);
    dialog.remove();
  });

  it("is ignored while a drag or resize is in progress", () => {
    const { store } = editing();
    const moving = document.createElement("div");
    moving.className = "react-draggable-dragging";
    document.body.appendChild(moving);
    fireEvent.keyDown(document.body, { key: "Escape" });
    expect(isEditing(store)).toBe(true);
    moving.className = "resizing";
    fireEvent.keyDown(document.body, { key: "Escape" });
    expect(isEditing(store)).toBe(true);
    moving.remove();
  });

  it("is ignored when an inner handler already handled the event", () => {
    const { store } = editing();
    const inner = (event: KeyboardEvent) => event.preventDefault();
    document.body.addEventListener("keydown", inner);
    fireEvent.keyDown(document.body, { key: "Escape" });
    expect(isEditing(store)).toBe(true);
    document.body.removeEventListener("keydown", inner);
  });
});
