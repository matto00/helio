import { render, screen } from "@testing-library/react";

import { CombinedProposalReview } from "./CombinedProposalReview";
import type { CombinedProposal } from "../types/combinedProposal";

beforeAll(() => {
  // jsdom does not implement <dialog> showModal/close natively.
  HTMLDialogElement.prototype.showModal = jest.fn(function (this: HTMLDialogElement) {
    this.open = true;
  });
  HTMLDialogElement.prototype.close = jest.fn(function (this: HTMLDialogElement) {
    this.open = false;
  });
});

const appearance = { background: "#20232f", gridBackground: "#263040" };

function proposal(withAppearance: boolean): CombinedProposal {
  return {
    pipeline: {
      pipelineName: "Sales pipeline",
      roots: [{ type: "static", name: "Demo source", config: {} }],
      steps: [],
      outputs: [{ kind: "table", name: "SalesMetrics" }],
    },
    dashboard: {
      dashboardName: "Sales overview",
      panels: [{ title: "Total", type: "output", outputId: "$pipelineOutput" }],
      ...(withAppearance
        ? {
            appearance: {
              ...appearance,
              canvas: { kind: "texture" as const, texture: "paper" as const },
            },
          }
        : {}),
    },
  };
}

function renderReview(p: CombinedProposal) {
  render(
    <CombinedProposalReview
      proposal={p}
      applying={false}
      onAccept={jest.fn()}
      onReject={jest.fn()}
    />,
  );
}

describe("CombinedProposalReview background line (HEL-2084)", () => {
  it("says the dashboard half includes a custom background", () => {
    renderReview(proposal(true));
    expect(screen.getByText("Includes a custom background")).toBeInTheDocument();
  });

  it("shows no background line when the dashboard half has no appearance", () => {
    renderReview(proposal(false));
    expect(screen.queryByText("Includes a custom background")).not.toBeInTheDocument();
  });
});
