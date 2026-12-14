import type { ComponentProps } from "react";
import { render, screen, fireEvent } from "@testing-library/react";

import { ProposalReview, type ReviewOutput } from "./ProposalReview";
import type { DashboardProposal } from "../types/proposal";
import { INERT_PROPOSAL_PANEL_FIELDS } from "../types/proposalInertFields";
import { createNameIndex } from "../../../shared/resourceNames";

beforeAll(() => {
  // jsdom does not implement <dialog> showModal/close natively; stub them.
  HTMLDialogElement.prototype.showModal = jest.fn(function (this: HTMLDialogElement) {
    this.open = true;
  });
  HTMLDialogElement.prototype.close = jest.fn(function (this: HTMLDialogElement) {
    this.open = false;
  });
});

const outputTypeId = "output-1";
const missingOutputId = "output-missing";

const outputsById: Record<string, ReviewOutput> = {
  [outputTypeId]: { name: "Sales Output" },
};

function makeProposal(): DashboardProposal {
  return {
    dashboardName: "Regional Sales",
    panels: [
      {
        title: "Total Revenue",
        type: "output",
        outputId: outputTypeId,
        fieldMapping: { value: "revenue" },
        layout: { x: 0, y: 0, w: 4, h: 3 },
      },
      {
        title: "Notes",
        type: "text",
      },
    ],
  };
}

function renderReview(overrides: Partial<ComponentProps<typeof ProposalReview>> = {}) {
  const onAccept = jest.fn();
  const onReject = jest.fn();
  render(
    <ProposalReview
      proposal={makeProposal()}
      outputsById={outputsById}
      outputsStatus="succeeded"
      applying={false}
      onAccept={onAccept}
      onReject={onReject}
      {...overrides}
    />,
  );
  return { onAccept, onReject };
}

describe("ProposalReview", () => {
  it("renders the dashboard name, panels, and their bindings", () => {
    renderReview();
    expect(screen.getByLabelText("Dashboard name")).toHaveValue("Regional Sales");
    expect(screen.getByLabelText("Panel 1 title")).toHaveValue("Total Revenue");
    expect(screen.getByLabelText("Panel 2 title")).toHaveValue("Notes");
    expect(screen.getByText("Sales Output")).toBeInTheDocument();
  });

  // HEL-1547 / HEL-2042: the panel-level fieldMapping is inert (apply never reads it), so no "Mapping" row.
  it("shows no Mapping row and none of the mapping's text", () => {
    renderReview();
    const text = document.body.textContent ?? "";
    expect(screen.queryByText("Mapping")).not.toBeInTheDocument();
    expect(text).not.toContain("value → revenue");
    expect(text).not.toContain("revenue");
  });

  it("shows none of the nine inert panel fields", () => {
    const inert = {
      fieldMapping: { value: "inert-mapping-text" },
      aggregation: { fn: "inert-aggregation-text" },
      label: "inert-label-text",
      unit: "inert-unit-text",
      chartType: "inert-charttype-text",
      xAxisLabel: "inert-xaxis-text",
      yAxisLabel: "inert-yaxis-text",
      seriesColors: ["inert-colors-text"],
      sort: "inert-sort-text",
    };
    expect(Object.keys(inert).sort()).toEqual([...INERT_PROPOSAL_PANEL_FIELDS].sort());
    renderReview({
      proposal: {
        dashboardName: "Inert",
        panels: [
          {
            title: "Total",
            type: "output",
            outputId: outputTypeId,
            ...inert,
            config: { outputId: missingOutputId, ...inert },
          },
        ],
      } as DashboardProposal,
    });
    const text = document.body.textContent ?? "";
    expect(text).not.toMatch(/inert-/);
    expect(text).not.toContain(missingOutputId);
  });

  it("shows the applied extras (content, controls) as plain rows and names a bound Output", () => {
    renderReview({
      proposal: {
        dashboardName: "Extras",
        panels: [
          { title: "Note", type: "text", content: "Hello board" },
          {
            title: "Board",
            type: "output",
            outputId: outputTypeId,
            controls: [{ id: "c-1", kind: "dropdown", column: "region", label: "Region" }],
          },
        ],
      },
    });
    expect(screen.getByText("Hello board")).toBeInTheDocument();
    expect(screen.getByText(/dropdown region Region/)).toBeInTheDocument();
    expect(document.body.textContent).not.toContain("c-1");
  });

  it("never prints the Output id, and names an Output known only from the index", () => {
    const id = "0b6f7a3e-1c2d-4e5f-8a9b-0c1d2e3f4a5b";
    renderReview({
      proposal: { dashboardName: "N", panels: [{ title: "P", type: "output", outputId: id }] },
      outputsById: {},
      outputsStatus: "succeeded",
      nameIndex: createNameIndex([{ id, kind: "output", name: "Indexed Output" }]),
    });
    expect(screen.getByText("Indexed Output")).toBeInTheDocument();
    expect(document.body.textContent).not.toContain(id);
  });

  it("falls back to 'an existing Output', never the id, when the Output is unnamed", () => {
    renderReview({
      proposal: {
        dashboardName: "N",
        panels: [{ title: "P", type: "output", outputId: "dt-secret-id-12345" }],
      },
      outputsById: {},
      outputsStatus: "failed",
    });
    expect(screen.getByText("an existing Output")).toBeInTheDocument();
    expect(document.body.textContent).not.toContain("dt-secret-id-12345");
  });

  it("reads layout as words (1-based column and row) and keeps the custom-background note", () => {
    renderReview();
    expect(screen.getByText("Column 1, row 1 · 4 × 3")).toBeInTheDocument();
    expect(document.body.textContent).not.toMatch(/x0 y0/);
  });

  it("has a Show details toggle whose raw JSON carries the ids and the inert fields", () => {
    renderReview();
    expect(document.body.textContent).not.toContain(outputTypeId);
    fireEvent.click(screen.getByRole("button", { name: "Show details" }));
    expect(document.body.textContent).toContain(outputTypeId);
    expect(document.body.textContent).toContain('"fieldMapping"');
  });

  it("default view never shows JSON text", () => {
    renderReview();
    expect(document.body.textContent).not.toContain('{"');
  });

  it("accepts the edited proposal (edited title, dashboard name preserved)", () => {
    const { onAccept } = renderReview();
    fireEvent.change(screen.getByLabelText("Panel 1 title"), { target: { value: "Revenue" } });
    fireEvent.click(screen.getByRole("button", { name: /accept & create/i }));

    expect(onAccept).toHaveBeenCalledTimes(1);
    const edited: DashboardProposal = onAccept.mock.calls[0][0];
    expect(edited.dashboardName).toBe("Regional Sales");
    expect(edited.panels[0].title).toBe("Revenue");
    expect(edited.panels).toHaveLength(2);
  });

  it("removing a panel excludes it from the accepted proposal", () => {
    const { onAccept } = renderReview();
    fireEvent.click(screen.getByRole("button", { name: /remove panel notes/i }));
    fireEvent.click(screen.getByRole("button", { name: /accept & create/i }));

    const edited: DashboardProposal = onAccept.mock.calls[0][0];
    expect(edited.panels).toHaveLength(1);
    expect(edited.panels[0].title).toBe("Total Revenue");
  });

  it("reject writes nothing (calls onReject, never onAccept)", () => {
    const { onAccept, onReject } = renderReview();
    fireEvent.click(screen.getByRole("button", { name: /reject/i }));
    expect(onReject).toHaveBeenCalledTimes(1);
    expect(onAccept).not.toHaveBeenCalled();
  });

  it("flags a panel bound to an Output id that does not resolve in this workspace", () => {
    const proposal: DashboardProposal = {
      dashboardName: "Bad",
      panels: [{ title: "X", type: "output", outputId: missingOutputId }],
    };
    renderReview({ proposal, outputsStatus: "succeeded" });
    expect(screen.getByText(/Bound Output not found in this workspace/i)).toBeInTheDocument();
  });

  // HEL-2042 D2b: never claim "not found" before the workspace's Outputs have loaded (or when the load failed).
  it.each(["loading", "idle", "failed"] as const)(
    "shows no 'not found' claim while Outputs are %s",
    (outputsStatus) => {
      const proposal: DashboardProposal = {
        dashboardName: "Bad",
        panels: [{ title: "X", type: "output", outputId: missingOutputId }],
      };
      renderReview({ proposal, outputsById: {}, outputsStatus });
      expect(screen.queryByText(/not found/i)).not.toBeInTheDocument();
      expect(document.body.textContent).not.toContain(missingOutputId);
      if (outputsStatus === "failed") {
        expect(screen.getByText("an existing Output")).toBeInTheDocument();
      } else {
        expect(screen.getByText("Loading…")).toBeInTheDocument();
      }
    },
  );

  it("flags an unbound output panel with a 'no Output bound' warning (HEL-310)", () => {
    const proposal: DashboardProposal = {
      dashboardName: "Unbound Output",
      panels: [{ title: "Top Metrics", type: "output" }],
    };
    renderReview({ proposal });
    expect(screen.getByText("No Output bound")).toBeInTheDocument();
  });

  it("disables accept while applying and shows a server error", () => {
    renderReview({ applying: true, error: "Panels can only bind to a real Output" });
    expect(screen.getByRole("button", { name: /creating/i })).toBeDisabled();
    expect(screen.getByText("Panels can only bind to a real Output")).toBeInTheDocument();
  });
});
