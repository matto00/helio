import type { ComponentProps } from "react";
import { render, screen, fireEvent } from "@testing-library/react";

import { CombinedProposalReview } from "./CombinedProposalReview";
import type { CombinedProposal } from "../types/combinedProposal";
import { createNameIndex } from "../../../shared/resourceNames";

beforeAll(() => {
  // jsdom does not implement <dialog> showModal/close natively — mirrors
  // ProposalReview.test.tsx's own stub.
  HTMLDialogElement.prototype.showModal = jest.fn(function (this: HTMLDialogElement) {
    this.open = true;
  });
  HTMLDialogElement.prototype.close = jest.fn(function (this: HTMLDialogElement) {
    this.open = false;
  });
});

function makeProposal(overrides: Partial<CombinedProposal> = {}): CombinedProposal {
  return {
    pipeline: {
      pipelineName: "Sales pipeline",
      roots: [{ type: "static", name: "Demo source", config: {} }],
      steps: [],
      outputs: [{ kind: "table", name: "SalesMetrics" }],
    },
    dashboard: {
      dashboardName: "Sales overview",
      panels: [
        {
          title: "Total sales",
          type: "output",
          outputId: "$pipelineOutput",
          fieldMapping: { value: "amount" },
        },
        {
          title: "Notes",
          type: "text",
          content: "hello",
        },
      ],
    },
    ...overrides,
  };
}

function renderReview(overrides: Partial<ComponentProps<typeof CombinedProposalReview>> = {}) {
  const onAccept = jest.fn();
  const onReject = jest.fn();
  render(
    <CombinedProposalReview
      proposal={makeProposal()}
      applying={false}
      onAccept={onAccept}
      onReject={onReject}
      {...overrides}
    />,
  );
  return { onAccept, onReject };
}

describe("CombinedProposalReview", () => {
  it("renders the nested pipeline proposal (via PipelineProposalSummary)", () => {
    renderReview();
    expect(screen.getByText(/Pipeline — Sales pipeline/)).toBeInTheDocument();
    expect(screen.getByText("SalesMetrics")).toBeInTheDocument();
  });

  it("renders the nested dashboard proposal's name and panel list", () => {
    renderReview();
    expect(screen.getByText(/Dashboard — Sales overview/)).toBeInTheDocument();
    expect(screen.getByText("Total sales")).toBeInTheDocument();
    expect(screen.getByText("Notes")).toBeInTheDocument();
  });

  // design.md Risk 1 — a panel bound to the reserved "$pipelineOutput" sentinel must render as
  // referencing this proposal's own pipeline output, never as an unresolved/invalid outputId.
  it('special-cases a panel bound to the "$pipelineOutput" sentinel', () => {
    renderReview();
    expect(screen.getByText("This pipeline's own output")).toBeInTheDocument();
    expect(screen.queryByText("$pipelineOutput")).not.toBeInTheDocument();
  });

  it("names a real (non-sentinel) Output from the index and never prints its id", () => {
    const id = "0b6f7a3e-1c2d-4e5f-8a9b-0c1d2e3f4a5b";
    renderReview({
      proposal: makeProposal({
        dashboard: {
          dashboardName: "Sales overview",
          panels: [{ title: "Total sales", type: "output", outputId: id }],
        },
      }),
      nameIndex: createNameIndex([{ id, kind: "output", name: "Indexed Output" }]),
      outputsStatus: "succeeded",
    });
    expect(screen.getByText("Indexed Output")).toBeInTheDocument();
    expect(document.body.textContent).not.toContain(id);
  });

  it("reads 'an existing Output' for an unnamed Output and claims nothing while Outputs load", () => {
    renderReview({
      proposal: makeProposal({
        dashboard: {
          dashboardName: "Sales overview",
          panels: [{ title: "Total sales", type: "output", outputId: "dt-real-id-77" }],
        },
      }),
      outputsStatus: "failed",
    });
    expect(screen.getByText("an existing Output")).toBeInTheDocument();
    expect(document.body.textContent).not.toContain("dt-real-id-77");
  });

  it("shows Loading… for an Output row while the Outputs list has not loaded", () => {
    renderReview({
      proposal: makeProposal({
        dashboard: {
          dashboardName: "Sales overview",
          panels: [{ title: "Total sales", type: "output", outputId: "dt-real-id-77" }],
        },
      }),
      outputsStatus: "loading",
    });
    expect(screen.getByText("Loading…")).toBeInTheDocument();
  });

  // HEL-1547 / HEL-2042: the panel-level mapping is inert, so it is no longer shown.
  it("shows no Mapping row and none of the mapping's text", () => {
    renderReview();
    expect(screen.queryByText("Mapping")).not.toBeInTheDocument();
    expect(document.body.textContent).not.toContain("value → amount");
  });

  it("shows none of the nine inert panel fields", () => {
    renderReview({
      proposal: makeProposal({
        dashboard: {
          dashboardName: "Sales overview",
          panels: [
            {
              title: "Total sales",
              type: "output",
              outputId: "$pipelineOutput",
              fieldMapping: { value: "inert-mapping-text" },
              aggregation: { fn: "inert-aggregation-text" },
              label: "inert-label-text",
              unit: "inert-unit-text",
              chartType: "inert-charttype-text",
              xAxisLabel: "inert-xaxis-text",
              yAxisLabel: "inert-yaxis-text",
              seriesColors: ["inert-colors-text"],
              sort: "inert-sort-text",
            },
          ],
        },
      } as unknown as Partial<CombinedProposal>),
    });
    expect(document.body.textContent).not.toMatch(/inert-/);
  });

  it("keeps the layout-free summary readable: panel type as a plain word, no JSON", () => {
    renderReview();
    expect(document.body.textContent).not.toContain('{"');
    expect(screen.getByText("hello")).toBeInTheDocument();
  });

  it("has one Show details toggle whose raw JSON carries what the summary hides", () => {
    renderReview();
    expect(document.body.textContent).not.toContain("fieldMapping");
    fireEvent.click(screen.getByRole("button", { name: "Show details" }));
    expect(document.body.textContent).toContain('"fieldMapping"');
    expect(screen.getAllByRole("button", { name: /show details|hide details/i })).toHaveLength(1);
  });

  it("renders a 'no panels' message when the dashboard proposal has no panels", () => {
    renderReview({
      proposal: makeProposal({ dashboard: { dashboardName: "Empty dashboard", panels: [] } }),
    });
    expect(screen.getByText("No panels proposed.")).toBeInTheDocument();
  });

  it("clicking Accept calls onAccept exactly once, covering both halves", () => {
    const { onAccept } = renderReview();
    fireEvent.click(screen.getByRole("button", { name: /accept & create/i }));
    expect(onAccept).toHaveBeenCalledTimes(1);
    // Only a single Accept/Reject pair renders — no second, dashboard-scoped footer.
    expect(screen.getAllByRole("button", { name: /accept/i })).toHaveLength(1);
  });

  it("clicking Reject calls onReject", () => {
    const { onReject } = renderReview();
    fireEvent.click(screen.getByRole("button", { name: /reject/i }));
    expect(onReject).toHaveBeenCalledTimes(1);
    expect(screen.getAllByRole("button", { name: /reject/i })).toHaveLength(1);
  });

  it("applying disables both Accept and Reject", () => {
    renderReview({ applying: true });
    expect(screen.getByRole("button", { name: /creating/i })).toBeDisabled();
    expect(screen.getByRole("button", { name: /reject/i })).toBeDisabled();
  });

  it("shows a server error via InlineError", () => {
    renderReview({ error: "Something went wrong" });
    expect(screen.getByText("Something went wrong")).toBeInTheDocument();
  });
});
