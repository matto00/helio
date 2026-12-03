import { fireEvent, screen } from "@testing-library/react";
import { renderWithStore } from "../../../test/renderWithStore";
import {
  makeDividerPanel,
  makeFormPanel,
  makeImagePanel,
  makeMarkdownPanel,
  makeOutputPanel,
} from "../../../test/panelFixtures";
import { getAssertionStatus as getAssertionStatusRequest } from "../../pipelines/services/outputService";
import { usePanelData } from "../hooks/usePanelData";
import { PanelCard } from "./PanelCard";
import { ownDashboardsInThisFile } from "../../../test/seedOwnedDashboard";

// HEL-1780 D1 planned fixture migration: the panels rendered here belong to dashboards the caller owns.
ownDashboardsInThisFile("d1", "dashboard-1");

// jest.fn() (not a plain factory function), matching MobilePanelStack.test.tsx's
// convention — HEL-539's retry test below overrides the return value to
// simulate a failed fetch.
jest.mock("../hooks/usePanelData", () => ({
  usePanelData: jest.fn(() => ({
    data: null,
    rawRows: null,
    headers: null,
    isLoading: false,
    error: null,
    errorKind: null,
    noData: true,
    neverMaterialized: false,
    rowsTruncated: false,
    refresh: jest.fn(),
    queueRefresh: jest.fn(),
    isRefreshing: false,
  })),
}));

const mockUsePanelData = jest.mocked(usePanelData);

jest.mock("../hooks/usePanelPolling", () => ({
  usePanelPolling: jest.fn(),
}));

// HEL-579 task 2.8 — `usePanelRunRefresh` internally calls `useOutputMeta`,
// which owns its OWN internal `useState`/async-fetch cycle entirely
// independent of `usePanelData`/memo props (see `PanelCardBody.fanoutStatus.
// test.tsx`'s identical mock). Left real, its async `setIsLoading` landing at
// an indeterminate microtask tick causes `PanelCardBody` to re-render for a
// reason that has nothing to do with prop stability, confounding the
// reference-stability assertions in the last describe block below.
jest.mock("../hooks/usePanelRunRefresh", () => ({
  usePanelRunRefresh: jest.fn(),
}));

jest.mock("../../pipelines/services/outputService", () => ({
  getAssertionStatus: jest.fn(),
  getOutputById: jest.fn(() => new Promise(() => {})), // never resolves — body stays a skeleton
  // HEL-579 task 2.8 — never resolves either, so the real `usePanelData`'s
  // pending pagination state is stable for the whole test (no store update
  // firing a SECOND, data-driven re-render that would confound the
  // "unrelated re-render" assertion).
  getOutputRows: jest.fn(() => new Promise(() => {})),
}));

const getAssertionStatusMock = jest.mocked(getAssertionStatusRequest);

jest.mock("../services/panelService", () => ({
  duplicatePanel: jest.fn(),
  fetchPanels: jest.fn(),
}));

// Every callback prop is a no-op stub — this suite only exercises the
// HEL-576 invalid-data badge / fetch-dispatch behavior, not the card's
// drag/rename/delete interactions (covered elsewhere via PanelGrid).
const noopProps = {
  theme: "dark" as const,
  isDragging: false,
  dashboardId: "d1",
  isEditingTitle: false,
  editingTitle: "",
  editingTitleError: null,
  isConfirmingDelete: false,
  onMouseDown: jest.fn(),
  onCardClick: jest.fn(),
  onStartEdit: jest.fn(),
  onTitleChange: jest.fn(),
  onTitleKeyDown: jest.fn(),
  onTitleBlur: jest.fn(),
  onRequestDelete: jest.fn(),
  onCancelDelete: jest.fn(),
  onDetail: jest.fn(),
};

// HEL-579 design.md Goals / spec.md "no Refresh control for a non-output
// panel" — the control is gated on `getOutputId(panel)`, computed from the
// real `panel` prop (not the mocked hook), so this exercises the real gate
// regardless of what `usePanelData` returns.
describe("PanelCard — HEL-579 manual refresh control placement (tasks 2.4/2.5)", () => {
  beforeEach(() => {
    getAssertionStatusMock.mockReset();
    getAssertionStatusMock.mockResolvedValue({
      outputId: "output-1",
      invalid: false,
      failedRuleCount: 0,
    });
    mockUsePanelData.mockReturnValue({
      data: null,
      rawRows: null,
      headers: null,
      isLoading: false,
      error: null,
      errorKind: null,
      noData: true,
      neverMaterialized: false,
      rowsTruncated: false,
      refresh: jest.fn(),
      queueRefresh: jest.fn(),
      isRefreshing: false,
    });
  });

  it("renders a Refresh control for an output-bound panel", () => {
    const panel = makeOutputPanel({ title: "Revenue" });
    renderWithStore(<PanelCard panel={panel} {...noopProps} />, { panels: { items: [] } });

    expect(screen.getByRole("button", { name: "Refresh Revenue" })).toBeInTheDocument();
  });

  it.each([
    ["markdown", () => makeMarkdownPanel({ title: "Notes" })],
    ["image", () => makeImagePanel({ title: "Logo" })],
    ["divider", () => makeDividerPanel({ title: "Sep" })],
    ["form", () => makeFormPanel({ title: "Intake" })],
  ] as const)("renders no Refresh control for a %s panel (no bound Output)", (_kind, makePanel) => {
    const panel = makePanel();
    renderWithStore(<PanelCard panel={panel} {...noopProps} />, { panels: { items: [] } });

    expect(screen.queryByRole("button", { name: /^Refresh /i })).not.toBeInTheDocument();
  });
});

// HEL-579 design.md D3 / spec.md "repeat manual activation while loading is
// a no-op" — the component-level guard (`disabled={isRefreshing}`), belt-
// and-suspenders on top of the hook-level guard (task 1.1).
describe("PanelCard — HEL-579 manual refresh activation + guard (tasks 2.6/2.7)", () => {
  beforeEach(() => {
    getAssertionStatusMock.mockReset();
    getAssertionStatusMock.mockResolvedValue({
      outputId: "output-1",
      invalid: false,
      failedRuleCount: 0,
    });
  });

  it("activating the control calls refresh()", () => {
    const refresh = jest.fn();
    mockUsePanelData.mockReturnValue({
      data: null,
      rawRows: null,
      headers: null,
      isLoading: false,
      error: null,
      errorKind: null,
      noData: true,
      neverMaterialized: false,
      rowsTruncated: false,
      refresh,
      queueRefresh: jest.fn(),
      isRefreshing: false,
    });
    const panel = makeOutputPanel({ title: "Revenue" });
    renderWithStore(<PanelCard panel={panel} {...noopProps} />, { panels: { items: [] } });

    fireEvent.click(screen.getByRole("button", { name: "Refresh Revenue" }));
    expect(refresh).toHaveBeenCalledTimes(1);
  });

  it("activating it again while isRefreshing is true does not call refresh() again (disabled, native button)", () => {
    const refresh = jest.fn();
    mockUsePanelData.mockReturnValue({
      data: null,
      rawRows: null,
      headers: null,
      isLoading: false,
      error: null,
      errorKind: null,
      noData: true,
      neverMaterialized: false,
      rowsTruncated: false,
      refresh,
      queueRefresh: jest.fn(),
      isRefreshing: true,
    });
    const panel = makeOutputPanel({ title: "Revenue" });
    renderWithStore(<PanelCard panel={panel} {...noopProps} />, { panels: { items: [] } });

    const button = screen.getByRole("button", { name: "Refresh Revenue" });
    expect(button).toBeDisabled();
    fireEvent.click(button);
    expect(refresh).not.toHaveBeenCalled();
  });

  // Matches AnalyzeWithAiConfig.test.tsx's established convention for this
  // codebase: `@testing-library/user-event` is not a dependency, so a native
  // `<button>`'s Enter/Space activation is verified as two platform
  // guarantees rather than a synthesized keypress — (1) genuinely focusable
  // and in the tab order (real `<button>`, no `tabindex="-1"`, not
  // `aria-hidden`, not disabled) and (2) a click (the SAME handler Enter/
  // Space would reach) activates it.
  it("the control is a real, focusable, non-disabled button reachable by keyboard", () => {
    const refresh = jest.fn();
    mockUsePanelData.mockReturnValue({
      data: null,
      rawRows: null,
      headers: null,
      isLoading: false,
      error: null,
      errorKind: null,
      noData: true,
      neverMaterialized: false,
      rowsTruncated: false,
      refresh,
      queueRefresh: jest.fn(),
      isRefreshing: false,
    });
    const panel = makeOutputPanel({ title: "Revenue" });
    renderWithStore(<PanelCard panel={panel} {...noopProps} />, { panels: { items: [] } });

    const button = screen.getByRole("button", { name: "Refresh Revenue" });
    expect(button.tagName).toBe("BUTTON");
    expect(button).not.toBeDisabled();
    expect(button).not.toHaveAttribute("tabindex", "-1");
    expect(button).not.toHaveAttribute("aria-hidden");

    button.focus();
    expect(button).toHaveFocus();
    fireEvent.click(button);
    expect(refresh).toHaveBeenCalledTimes(1);
  });
});
