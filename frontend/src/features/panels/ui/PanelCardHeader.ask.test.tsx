// HEL-2031 D6: the panel menu's "Ask about this panel": exact order per case, only for a live Output panel, only with the
// shell's opener (the public viewer has none), the per-panel focus-return selector, and the call it makes.
import { fireEvent, render, screen } from "@testing-library/react";

import { PanelAskProvider } from "../../ask/PanelAskContext";
import { DashboardAccessProvider } from "../../dashboards/state/dashboardAccessContext";
import type { DashboardAccessRole } from "../../dashboards/types/dashboard";
import { makeMarkdownPanel, makeOutputPanel } from "../../../test/panelFixtures";
import type { Panel } from "../types/panel";
import { PanelCardHeader } from "./PanelCardHeader";

const noop = jest.fn();
const outputPanel = makeOutputPanel({
  id: "p1",
  dashboardId: "d1",
  title: "Revenue",
  config: { outputId: "o1" },
});

interface Opts {
  role?: DashboardAccessRole;
  panel?: Panel;
  outputId?: string | null;
  inspect?: boolean;
  removed?: boolean;
  open?: jest.Mock | null;
}

function renderHeader({
  role = "owner",
  panel = outputPanel,
  outputId = "o1",
  inspect = false,
  removed = false,
  open = jest.fn(),
}: Opts = {}) {
  const header = (
    <PanelCardHeader
      panel={panel}
      isEditingTitle={false}
      editingTitle=""
      editingTitleError={null}
      isConfirmingDelete={false}
      outputId={outputId}
      refresh={noop}
      isRefreshing={false}
      isPending={() => false}
      chartInspectConfig={inspect ? ({} as never) : null}
      onCancelDelete={noop}
      handleConfirmDelete={noop}
      handleOpenFullscreen={noop}
      handleRename={noop}
      handleDetail={noop}
      handleDuplicate={noop}
      handleOpenInspectFromMenu={noop}
      handleRequestDelete={noop}
      handleTitleInputChange={noop}
      handleTitleKeyDown={noop}
      handleTitleBlur={noop}
      removed={removed}
      onBind={removed ? noop : undefined}
    />
  );
  return render(
    <DashboardAccessProvider role={role}>
      {open ? <PanelAskProvider openPanelAsk={open}>{header}</PanelAskProvider> : header}
    </DashboardAccessProvider>,
  );
}

function menu(title = "Revenue"): string[] {
  fireEvent.click(screen.getByRole("button", { name: `${title} panel actions` }));
  return screen.getAllByRole("menuitem").map((el) => el.textContent?.trim() ?? "");
}

describe("PanelCardHeader Ask about this panel", () => {
  it("owner and editor: Ask sits after Duplicate and before Delete (after Inspect when present)", () => {
    for (const role of ["owner", "editor"] as const) {
      const a = renderHeader({ role });
      expect(menu()).toEqual([
        "Rename",
        "Customize",
        "Duplicate",
        "Ask about this panel",
        "Delete",
      ]);
      a.unmount();
      const b = renderHeader({ role, inspect: true });
      expect(menu()).toEqual([
        "Rename",
        "Customize",
        "Duplicate",
        "Inspect",
        "Ask about this panel",
        "Delete",
      ]);
      b.unmount();
    }
  });

  it("viewer: View details, [Inspect], then Ask", () => {
    const a = renderHeader({ role: "viewer" });
    expect(menu()).toEqual(["View details", "Ask about this panel"]);
    a.unmount();
    renderHeader({ role: "viewer", inspect: true });
    expect(menu()).toEqual(["View details", "Inspect", "Ask about this panel"]);
  });

  it("a removed-Output panel has no Ask item", () => {
    renderHeader({ removed: true });
    expect(menu()).toEqual(["Rename", "Bind to another Output", "Delete"]);
  });

  it("a non-Output panel has no Ask item", () => {
    renderHeader({
      panel: makeMarkdownPanel({ id: "m1", dashboardId: "d1", title: "Revenue" }),
      outputId: null,
    });
    expect(menu()).toEqual(["Rename", "Customize", "Duplicate", "Delete"]);
  });

  it("an Output panel with no bound Output has no Ask item", () => {
    renderHeader({
      panel: makeOutputPanel({
        id: "p1",
        dashboardId: "d1",
        title: "Revenue",
        config: { outputId: "" },
      }),
      outputId: null,
    });
    expect(menu()).toEqual(["Rename", "Customize", "Duplicate", "Delete"]);
  });

  it("renders no Ask item without the shell's opener (the public viewer)", () => {
    renderHeader({ open: null });
    expect(menu()).toEqual(["Rename", "Customize", "Duplicate", "Delete"]);
  });

  it("carries a per-panel id on the menu trigger button", () => {
    renderHeader();
    expect(screen.getByRole("button", { name: "Revenue panel actions" })).toHaveAttribute(
      "data-panel-actions-for",
      "p1",
    );
  });

  it("choosing it opens the ask for this dashboard and panel, returning focus to this panel's trigger", () => {
    const open = jest.fn();
    renderHeader({ open });
    menu();
    fireEvent.click(screen.getByRole("menuitem", { name: "Ask about this panel" }));
    expect(open).toHaveBeenCalledTimes(1);
    expect(open).toHaveBeenCalledWith({
      dashboardId: "d1",
      panelId: "p1",
      restoreFocusSelector: 'button[data-panel-actions-for="p1"]',
    });
  });
});
