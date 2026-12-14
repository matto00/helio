import type { ComponentProps } from "react";
import { render, screen, fireEvent } from "@testing-library/react";

import { PatchSetReview } from "./PatchSetReview";
import type { PatchSetPreviewResponse } from "../types/patchSet";
import { createNameIndex } from "../../../shared/resourceNames";

beforeAll(() => {
  // jsdom does not implement <dialog> showModal/close natively; stub them
  // (mirrors ProposalReview.test.tsx's own stub).
  HTMLDialogElement.prototype.showModal = jest.fn(function (this: HTMLDialogElement) {
    this.open = true;
  });
  HTMLDialogElement.prototype.close = jest.fn(function (this: HTMLDialogElement) {
    this.open = false;
  });
});

const PANEL_ID = "0b6f7a3e-1c2d-4e5f-8a9b-0c1d2e3f4a5b";
const OUTPUT_ID = "9f8e7d6c-5b4a-4392-8170-6f5e4d3c2b1a";
const OTHER_OUTPUT_ID = "11111111-2222-4333-8444-555555555555";

function makePreview(): PatchSetPreviewResponse {
  return {
    edits: [
      {
        index: 0,
        kind: "panel",
        op: "update",
        before: { id: PANEL_ID, title: "Old title" },
        after: { id: PANEL_ID, title: "New title" },
        impact: [],
      },
      {
        index: 1,
        kind: "output",
        op: "delete",
        before: { id: OUTPUT_ID, name: "Sales" },
        after: null,
        impact: ["Panels shared by other users may be unbound"],
      },
    ],
  };
}

function renderReview(overrides: Partial<ComponentProps<typeof PatchSetReview>> = {}) {
  const onAccept = jest.fn();
  const onReject = jest.fn();
  render(
    <PatchSetReview
      preview={makePreview()}
      applying={false}
      onAccept={onAccept}
      onReject={onReject}
      {...overrides}
    />,
  );
  return { onAccept, onReject };
}

describe("PatchSetReview", () => {
  it("headers each edit with its operation word, kind noun and name; before/after are plain", () => {
    renderReview();
    expect(screen.getByText("Update panel · New title")).toBeInTheDocument();
    expect(screen.getByText("Delete Output · Sales")).toBeInTheDocument();
    expect(screen.getByText(/Panels shared by other users may be unbound/)).toBeInTheDocument();
    expect(screen.getByText("Old title")).toBeInTheDocument();
    expect(screen.getByText("New title")).toBeInTheDocument();
    // the raw keys of the wire (`op`/`kind` words) are not shown as such
    expect(screen.queryByText("update")).not.toBeInTheDocument();
    expect(screen.queryByText("delete")).not.toBeInTheDocument();
  });

  it("names the item in the header from the index when the preview carries no name", () => {
    renderReview({
      preview: {
        edits: [
          {
            index: 0,
            kind: "panel",
            op: "update",
            before: { id: PANEL_ID, type: "text" },
            after: { id: PANEL_ID, type: "markdown" },
            impact: [],
          },
        ],
      },
      nameIndex: createNameIndex([{ id: PANEL_ID, kind: "panel", name: "Revenue by month" }]),
    });
    expect(screen.getByText("Update panel · Revenue by month")).toBeInTheDocument();
  });

  it("clicking Accept calls onAccept", () => {
    const { onAccept } = renderReview();
    fireEvent.click(screen.getByRole("button", { name: /accept & apply/i }));
    expect(onAccept).toHaveBeenCalledTimes(1);
  });

  it("clicking Reject calls onReject", () => {
    const { onReject } = renderReview();
    fireEvent.click(screen.getByRole("button", { name: /reject/i }));
    expect(onReject).toHaveBeenCalledTimes(1);
  });

  it("applying disables both Accept and Reject", () => {
    renderReview({ applying: true });
    expect(screen.getByRole("button", { name: /applying/i })).toBeDisabled();
    expect(screen.getByRole("button", { name: /reject/i })).toBeDisabled();
  });

  it("shows a server error via InlineError", () => {
    renderReview({ error: "Something went wrong" });
    expect(screen.getByText("Something went wrong")).toBeInTheDocument();
  });

  it("renders an empty state when the patch set has no edits", () => {
    renderReview({ preview: { edits: [] } });
    expect(screen.getByText("This patch set has no edits.")).toBeInTheDocument();
  });

  // F-067 — an `update` edit shows only its changed field(s).
  it("isolates the changed field(s) of an update edit", () => {
    renderReview({
      preview: {
        edits: [
          {
            index: 0,
            kind: "panel",
            op: "update",
            before: { id: PANEL_ID, title: "Old title", unrelatedField: "same on both sides" },
            after: { id: PANEL_ID, title: "New title", unrelatedField: "same on both sides" },
            impact: [],
          },
        ],
      },
    });
    expect(screen.getByText("Title")).toBeInTheDocument();
    expect(screen.getByText("Old title")).toBeInTheDocument();
    expect(screen.getByText("New title")).toBeInTheDocument();
    expect(screen.queryByText("Unrelated field")).not.toBeInTheDocument();
    expect(screen.queryByText(/same on both sides/)).not.toBeInTheDocument();
    // The raw JSON panes are behind the toggle, not in the default view.
    expect(screen.queryByText("Before")).not.toBeInTheDocument();
    expect(document.body.textContent).not.toContain('"title"');
  });

  it("lists a nested config change by its path with before and after", () => {
    renderReview({
      preview: {
        edits: [
          {
            index: 0,
            kind: "panel",
            op: "update",
            before: { id: PANEL_ID, title: "Revenue", config: { chartType: "bar", keep: 1 } },
            after: { id: PANEL_ID, title: "Revenue", config: { chartType: "line", keep: 1 } },
            impact: [],
          },
        ],
      },
    });
    expect(screen.getByText("Config › Chart type")).toBeInTheDocument();
    expect(screen.getByText("bar")).toBeInTheDocument();
    expect(screen.getByText("line")).toBeInTheDocument();
    expect(screen.queryByText(/Keep/)).not.toBeInTheDocument();
    expect(document.body.textContent).not.toMatch(/an object/);
  });

  it("names both Outputs of a rebinding and never prints either id", () => {
    renderReview({
      preview: {
        edits: [
          {
            index: 0,
            kind: "panel",
            op: "update",
            before: { id: PANEL_ID, config: { outputId: OUTPUT_ID } },
            after: { id: PANEL_ID, config: { outputId: OTHER_OUTPUT_ID } },
            impact: [],
          },
        ],
      },
      nameIndex: createNameIndex([
        { id: OUTPUT_ID, kind: "output", name: "Sales" },
        { id: OTHER_OUTPUT_ID, kind: "output", name: "Costs" },
      ]),
    });
    expect(document.body.textContent).toContain("Sales");
    expect(document.body.textContent).toContain("Costs");
    for (const id of [PANEL_ID, OUTPUT_ID, OTHER_OUTPUT_ID]) {
      expect(document.body.textContent).not.toContain(id);
    }
  });

  it("hides ids and timestamps that differ, and says 'No visible changes' when only noise changed", () => {
    renderReview({
      preview: {
        edits: [
          {
            index: 0,
            kind: "panel",
            op: "update",
            before: { id: PANEL_ID, createdAt: "2026-01-01T00:00:00Z", updatedAt: "2026-02-01" },
            after: { id: OUTPUT_ID, createdAt: "2026-03-03T00:00:00Z", updatedAt: "2026-04-04" },
            impact: [],
          },
        ],
      },
    });
    expect(screen.getByText("No visible changes")).toBeInTheDocument();
    const text = document.body.textContent ?? "";
    expect(text).not.toMatch(/2026-0[1-4]/);
    expect(text).not.toContain(PANEL_ID);
    expect(text).not.toContain("Created at");
  });

  it("names the item a delete removes", () => {
    renderReview();
    expect(screen.getByText(/Removes the Sales Output/)).toBeInTheDocument();
    expect(document.body.textContent).not.toContain(OUTPUT_ID);
  });

  it("lists a create edit's meaningful fields without ids or timestamps", () => {
    renderReview({
      preview: {
        edits: [
          {
            index: 0,
            kind: "panel",
            op: "create",
            before: null,
            after: {
              id: "(pending)",
              title: "Fresh panel",
              type: "text",
              createdAt: "2026-05-05T00:00:00Z",
              config: { content: "hi there" },
            },
            impact: [],
          },
        ],
      },
    });
    expect(screen.getByText("Create panel · Fresh panel")).toBeInTheDocument();
    expect(screen.getByText("hi there", { exact: false })).toBeInTheDocument();
    expect(document.body.textContent).not.toContain("2026-05-05");
    expect(document.body.textContent).not.toContain("(pending)");
  });

  it("gives every edit its own Show details toggle with raw Before and After, ids included", () => {
    renderReview();
    const toggles = screen.getAllByRole("button", { name: /show details for edit/i });
    expect(toggles).toHaveLength(2);
    expect(toggles[1]).toHaveAccessibleName("Show details for edit 2");
    expect(document.body.textContent).not.toContain(PANEL_ID);
    fireEvent.click(toggles[0]);
    expect(screen.getByText("Before")).toBeInTheDocument();
    expect(screen.getByText("After")).toBeInTheDocument();
    expect(document.body.textContent).toContain(PANEL_ID);
  });

  it("names the stale targets in the conflict banner without ids", () => {
    renderReview({
      nameIndex: createNameIndex([{ id: PANEL_ID, kind: "panel", name: "Revenue" }]),
      conflict: {
        staleTargets: [
          { index: 1, kind: "panel", id: PANEL_ID },
          { index: 2, kind: "output", id: OUTPUT_ID },
        ],
      } as never,
    });
    const text = document.body.textContent ?? "";
    expect(text).toContain("edit 2 (the Revenue panel)");
    expect(text).toContain("edit 3 (an Output)");
    expect(text).not.toContain(PANEL_ID);
    expect(text).not.toContain(OUTPUT_ID);
  });
});
