import fs from "fs";
import path from "path";

import { fireEvent, screen, waitFor } from "@testing-library/react";

import { DashboardAccessProvider } from "../../../dashboards/state/dashboardAccessContext";
import { makeOutputPanel } from "../../../../test/panelFixtures";
import { renderWithStore } from "../../../../test/renderWithStore";
import {
  expectTapExpander,
  findMediaBlock,
  findRuleBody,
} from "../../../../shared/ui/tapTargetTestUtils";
import { deletePanel } from "../../services/panelService";
import type { Panel } from "../../types/panel";
import { RemovedPanelStackItem } from "./RemovedPanelStackItem";

// HEL-1863 CR1: the phone item's actions use the shared ConfirmInline and clear the 44px touch floor (DESIGN.md §3).
jest.mock("../../services/panelService", () => ({
  deletePanel: jest.fn(() => Promise.resolve()),
  fetchPanels: jest.fn(() => Promise.resolve([])),
}));

const removed = {
  ...makeOutputPanel({ id: "gone", dashboardId: "d1", title: "Revenue" }),
  outputAccess: "removed",
} as Panel;

function renderItem(role: "owner" | "editor" | "viewer") {
  return renderWithStore(
    <DashboardAccessProvider role={role}>
      <RemovedPanelStackItem panel={removed} className="panel-grid-card" style={{}} />
    </DashboardAccessProvider>,
    { panels: { items: [removed], status: "succeeded" as const, loadedDashboardId: "d1" } },
  );
}

describe("RemovedPanelStackItem actions", () => {
  beforeEach(() => jest.mocked(deletePanel).mockClear());

  it("Delete panel then the shared Confirm deletes the panel", async () => {
    renderItem("editor");
    fireEvent.click(screen.getByRole("button", { name: "Delete panel" }));
    fireEvent.click(screen.getByRole("button", { name: "Delete Revenue" }));
    await waitFor(() => expect(deletePanel).toHaveBeenCalledWith("gone"));
  });

  it("Cancel returns to Delete panel without deleting", () => {
    renderItem("editor");
    fireEvent.click(screen.getByRole("button", { name: "Delete panel" }));
    fireEvent.click(screen.getByRole("button", { name: "Cancel" }));
    expect(screen.getByRole("button", { name: "Delete panel" })).toBeInTheDocument();
    expect(deletePanel).not.toHaveBeenCalled();
  });

  it("offers a viewer no actions and only the owner a rebind", () => {
    const viewer = renderItem("viewer");
    expect(screen.queryByRole("button")).not.toBeInTheDocument();
    viewer.unmount();
    renderItem("editor");
    expect(
      screen.queryByRole("button", { name: "Bind to another Output" }),
    ).not.toBeInTheDocument();
  });

  it("gives the buttons a 44px hit expander on touch and narrow viewports", () => {
    const css = fs.readFileSync(path.join(__dirname, "RemovedPanelStackItem.css"), "utf-8");
    const mobile = findMediaBlock(css, "max-width: 768px), (pointer: coarse");
    expectTapExpander(mobile, ".mobile-panel-stack__removed-btn");
    expectTapExpander(mobile, ".mobile-panel-stack__removed-actions .ui-confirm-inline button");
    // The expanders tile only if every row is 28px (--control-sm) under a 16px (--space-4) gap: pin both sides.
    expect(
      findRuleBody(css, ".mobile-panel-stack__removed-actions .ui-confirm-inline button"),
    ).toMatch(/min-height:\s*var\(--control-sm\)\s*;/);
    expect(findRuleBody(css, ".mobile-panel-stack__removed-btn")).toMatch(
      /min-height:\s*var\(--control-sm\)\s*;/,
    );
    expect(findRuleBody(css, ".mobile-panel-stack__removed-actions")).toMatch(
      /gap:\s*var\(--space-4\)\s*;/,
    );
  });
});
