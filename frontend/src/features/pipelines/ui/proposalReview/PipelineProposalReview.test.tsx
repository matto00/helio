import type { ComponentProps } from "react";
import { render, screen, fireEvent } from "@testing-library/react";

import { PipelineProposalReview } from "./PipelineProposalReview";
import type { PipelineProposal } from "../../types/pipelineProposal";
import { createNameIndex } from "../../../../shared/resourceNames";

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

function makeProposal(overrides: Partial<PipelineProposal> = {}): PipelineProposal {
  return {
    pipelineName: "Sales pipeline",
    roots: [{ sourceId: "src-1" }],
    steps: [
      { clientId: "s1", type: "rename", config: { renames: { old: "new" } } },
      { clientId: "s2", type: "limit", config: { count: 100 }, enabled: false },
    ],
    outputs: [{ kind: "table", name: "SalesMetrics" }],
    ...overrides,
  };
}

function renderReview(overrides: Partial<ComponentProps<typeof PipelineProposalReview>> = {}) {
  const onAccept = jest.fn();
  const onReject = jest.fn();
  render(
    <PipelineProposalReview
      proposal={makeProposal()}
      applying={false}
      onAccept={onAccept}
      onReject={onReject}
      {...overrides}
    />,
  );
  return { onAccept, onReject };
}

describe("PipelineProposalReview", () => {
  it("renders the source, ordered steps, and proposed Outputs", () => {
    renderReview();

    expect(screen.getByText("Sales pipeline")).toBeInTheDocument();
    expect(screen.getByText("An existing data source")).toBeInTheDocument();
    expect(document.body.textContent).not.toContain("src-1");
    expect(screen.getByText("rename")).toBeInTheDocument();
    expect(screen.getByText("limit")).toBeInTheDocument();
    expect(screen.getByText("Disabled")).toBeInTheDocument();
    expect(screen.getByText("SalesMetrics")).toBeInTheDocument();
  });

  it("renders an inline source's type/name/config when no sourceId is present", () => {
    renderReview({
      proposal: makeProposal({
        roots: [{ type: "csv", name: "New CSV source", config: { path: "/tmp/data.csv" } }],
      }),
    });

    expect(screen.getByText(/New csv source "New CSV source"/)).toBeInTheDocument();
    expect(screen.getByText("Path")).toBeInTheDocument();
    expect(screen.getByText("/tmp/data.csv")).toBeInTheDocument();
  });

  it("names an existing source from the index and never prints its id", () => {
    renderReview({
      proposal: makeProposal({ roots: [{ sourceId: "0b6f7a3e-1c2d-4e5f-8a9b-0c1d2e3f4a5b" }] }),
      nameIndex: createNameIndex([
        { id: "0b6f7a3e-1c2d-4e5f-8a9b-0c1d2e3f4a5b", kind: "dataSource", name: "Orders" },
      ]),
    });
    expect(screen.getByText("Existing data source: Orders")).toBeInTheDocument();
    expect(document.body.textContent).not.toContain("0b6f7a3e");
  });

  // Spec: a step with several settings shows one labelled row per setting, never JSON.
  it("shows each step setting as a labelled row with a plain value, never JSON", () => {
    renderReview({
      proposal: makeProposal({
        steps: [
          { clientId: "s1", type: "rename", config: { renames: { old_name: "new_name" } } },
          {
            clientId: "s2",
            type: "filter",
            config: { conditions: [{ column: "status", operator: "eq", value: "open" }] },
          },
          { clientId: "s3", type: "aggregate", config: { groupBy: ["region", "month"] } },
        ],
      }),
    });
    expect(screen.getByText("Renames")).toBeInTheDocument();
    expect(screen.getByText("old_name → new_name")).toBeInTheDocument();
    expect(screen.getByText("status eq open")).toBeInTheDocument();
    expect(screen.getByText("region, month")).toBeInTheDocument();
    const text = document.body.textContent ?? "";
    expect(text).not.toContain('{"');
    expect(text).not.toContain('"renames"');
  });

  it("reads a step with no meaningful settings as 'No settings'", () => {
    renderReview({
      proposal: makeProposal({ steps: [{ clientId: "s1", type: "filter", config: {} }] }),
    });
    expect(screen.getByText("No settings")).toBeInTheDocument();
  });

  it("names a join's secondary source and never prints the source id", () => {
    renderReview({
      proposal: makeProposal({
        steps: [
          {
            clientId: "s1",
            type: "join",
            config: {
              secondaryInput: {
                kind: "source",
                dataSourceId: "9f8e7d6c-5b4a-4392-8170-6f5e4d3c2b1a",
              },
            },
          },
        ],
      }),
    });
    expect(document.body.textContent).toContain("a data source");
    expect(document.body.textContent).not.toContain("9f8e7d6c");
  });

  it("hides a SQL root's password in the default view and redacts it in the details", () => {
    renderReview({
      proposal: makeProposal({
        roots: [
          {
            type: "sql",
            name: "Warehouse",
            config: { host: "db.example.test", user: "ro", password: "hunter2" },
          },
        ],
      }),
    });
    expect(document.body.textContent).not.toContain("hunter2");
    expect(screen.getByText("hidden")).toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: "Show details" }));
    expect(document.body.textContent).not.toContain("hunter2");
    expect(document.body.textContent).toContain('"password": "***"');
  });

  it("offers one Show details toggle with the raw proposal", () => {
    renderReview();
    expect(document.body.textContent).not.toContain("src-1");
    fireEvent.click(screen.getByRole("button", { name: "Show details" }));
    expect(document.body.textContent).toContain('"sourceId": "src-1"');
  });

  it("renders a 'no steps' message when the proposal has no steps", () => {
    renderReview({ proposal: makeProposal({ steps: [] }) });
    expect(screen.getByText("No transform steps proposed.")).toBeInTheDocument();
  });

  it("clicking Accept calls onAccept", () => {
    const { onAccept } = renderReview();
    fireEvent.click(screen.getByRole("button", { name: /accept & create/i }));
    expect(onAccept).toHaveBeenCalledTimes(1);
  });

  it("clicking Reject calls onReject", () => {
    const { onReject } = renderReview();
    fireEvent.click(screen.getByRole("button", { name: /reject/i }));
    expect(onReject).toHaveBeenCalledTimes(1);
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

  // design.md D4 — a step kind the frontend's PipelineStepKind union doesn't recognize must still
  // render (type + best-effort config summary), never crash.
  it("renders an unrecognized step kind without crashing", () => {
    renderReview({
      proposal: makeProposal({
        steps: [{ clientId: "s1", type: "some_future_op", config: { fancy: true } }],
      }),
    });
    expect(screen.getByText("some_future_op")).toBeInTheDocument();
  });

  // HEL-914 task 6.8 — a proposal whose steps branch into more than one lane (two children
  // of the same parent step, each rooting its own lane per `buildLaneGraph`) must render
  // grouped by lane, label the branch lane by its parent step, surface a rejoin step's
  // second-input, and annotate a step with any Outputs bound to it — not a single flat list.
  it("renders multi-lane steps grouped by lane, with rejoin and per-step Output annotations", () => {
    renderReview({
      proposal: makeProposal({
        steps: [
          { clientId: "s1", type: "filter", config: {} },
          { clientId: "s2", type: "filter", config: {}, parentStepId: "s1" },
          {
            clientId: "s3",
            type: "join",
            config: { secondaryInput: { kind: "lane", stepId: "s2" } },
            parentStepId: "s1",
          },
        ],
        outputs: [{ kind: "table", name: "JoinedMetrics", nodeStepClientId: "s3" }],
      }),
    });

    expect(screen.getByText("3 steps across 3 lanes")).toBeInTheDocument();
    expect(screen.getByText("Primary lane")).toBeInTheDocument();
    expect(screen.getAllByText("Lane branching off step s1")).toHaveLength(2);
    expect(screen.getByText(/second input \(rejoin\): step s2/)).toBeInTheDocument();
    expect(screen.getByText(/Outputs: JoinedMetrics/)).toBeInTheDocument();
  });
});
