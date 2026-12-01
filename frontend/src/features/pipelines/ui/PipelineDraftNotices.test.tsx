import { render, screen } from "@testing-library/react";
import { AxiosError } from "axios";

import { noticeForSaveError, type DraftNotice } from "../hooks/draftSaveRequest";
import { pipelineStepToStep } from "../state/stepNarrowing";
import { PipelineDraftNotices } from "./PipelineDraftNotices";
import type { PipelinePageState } from "./spine/PipelineSpineLayout";
import { makeOutput, threeSteps } from "./pipelineSpineTestKit";

// HEL-1542: what the user reads when Save & run is refused over a lane reference. Red first against the pre-change builder,
// which rendered the server's step ids and named the lane target in the "Couldn't save step" prefix.
function pageWith(notice: DraftNotice): PipelinePageState {
  return {
    draftSave: {
      notice,
      reload: jest.fn(),
      dismissNotice: jest.fn(),
      confirmUndoWithDraft: jest.fn(),
    },
  } as unknown as PipelinePageState;
}

describe("PipelineDraftNotices on a refused lane reference (HEL-1542)", () => {
  it("reads with step labels only, names the saved step in the prefix, and keeps the draft", () => {
    const [limit, sort] = threeSteps().map(pipelineStepToStep);
    const target = { ...limit, id: "5c1e0d3a-4b27-4f10-9a52-0f6f5d2c9e11", label: "Limit" };
    const subject = { ...sort, id: "8a2f7b64-91cd-4d0e-b6a3-3c1d7e5f0a22", label: "Sort rows" };
    const err = new AxiosError("x", "ERR", undefined, undefined, {
      status: 400,
      data: {
        message: `Step '${subject.id}' has a lane reference to '${target.id}', which would be its descendant.`,
      },
    } as never);
    const mapped = noticeForSaveError(err, {
      steps: [target, subject],
      outputs: [],
      draftSteps: [target, subject],
    });
    if (!("notice" in mapped)) throw new Error("expected a notice");

    render(<PipelineDraftNotices page={pageWith(mapped.notice)} />);

    const alert = screen.getByRole("alert");
    expect(alert).toHaveTextContent(
      'Couldn\'t save: Step "Sort rows" has a lane reference to "Limit", which would be its descendant. Your draft is still here.',
    );
    expect(alert.textContent).not.toContain(subject.id);
    expect(alert.textContent).not.toContain(target.id);
  });
});

// HEL-1895: an Output subject is introduced as an Output, by name, with no id anywhere. Red first against the pre-change
// notice, which called every subject a step.
describe("PipelineDraftNotices on a refused insight read (HEL-1895)", () => {
  it("introduces an Output subject as an Output and shows Outputs by name", () => {
    const insight = makeOutput("4d9e12aa-weekly-0004", "Weekly summary", { kind: "insight" });
    const revenue = makeOutput("5f0a23bb-revenue-0005", "Revenue");
    const err = new AxiosError("x", "ERR", undefined, undefined, {
      status: 400,
      data: {
        message: `Output '${insight.id}': reads.outputs must name other non-insight Outputs: ${revenue.id}`,
      },
    } as never);
    const mapped = noticeForSaveError(err, {
      steps: [],
      outputs: [insight, revenue],
      draftSteps: [],
      draftOutputs: [insight],
    });
    if (!("notice" in mapped)) throw new Error("expected a notice");

    render(<PipelineDraftNotices page={pageWith(mapped.notice)} />);

    const alert = screen.getByRole("alert");
    expect(alert).toHaveTextContent(
      'Couldn\'t save Output "Weekly summary": reads.outputs must name other non-insight Outputs: "Revenue". Your draft is still here.',
    );
    expect(alert.textContent).not.toContain(insight.id);
    expect(alert.textContent).not.toContain(revenue.id);
  });

  it("keeps a step subject a step", () => {
    render(
      <PipelineDraftNotices
        page={pageWith({
          kind: "error",
          message: 'Step "Sort rows": bad',
          subject: { kind: "step", name: "Sort rows" },
        })}
      />,
    );
    expect(screen.getByRole("alert")).toHaveTextContent('Couldn\'t save step "Sort rows": bad.');
  });
});

// HEL-1894: one subject, one terminator.
function errorText(message: string, subject: { kind: "step" | "output"; name: string } | null) {
  render(<PipelineDraftNotices page={pageWith({ kind: "error", message, subject })} />);
  return (screen.getByRole("alert").querySelector("p")?.textContent ?? "").trim();
}

describe("PipelineDraftNotices wording (HEL-1894)", () => {
  const step = { kind: "step", name: "Sort rows" } as const;

  it("adds a period to a message with no terminator", () => {
    expect(errorText('Step "Sort rows": bad', step)).toBe(
      'Couldn\'t save step "Sort rows": bad. Your draft is still here.',
    );
  });

  it("does not double a period", () => {
    expect(errorText('Step "Sort rows": bad.', step)).toBe(
      'Couldn\'t save step "Sort rows": bad. Your draft is still here.',
    );
  });

  it.each(["bad?", "bad!"])("does not add to another terminator (%s)", (message) => {
    expect(errorText(`Step "Sort rows": ${message}`, step)).toBe(
      `Couldn't save step "Sort rows": ${message} Your draft is still here.`,
    );
  });

  it("does not add a period after a quoted name that ends in a terminator", () => {
    expect(errorText('Output "Weekly": reads "Why?"', { kind: "output", name: "Weekly" })).toBe(
      'Couldn\'t save Output "Weekly": reads "Why?" Your draft is still here.',
    );
  });

  it("names a step subject once in the colon form", () => {
    expect(
      errorText('Step "Filter rows": operator is not supported', {
        kind: "step",
        name: "Filter rows",
      }),
    ).toBe(
      'Couldn\'t save step "Filter rows": operator is not supported. Your draft is still here.',
    );
  });

  it("names an Output subject once in the colon form", () => {
    expect(errorText('Output "Weekly": bad shape', { kind: "output", name: "Weekly" })).toBe(
      'Couldn\'t save Output "Weekly": bad shape. Your draft is still here.',
    );
  });

  it("keeps a sentence-form message whole under the bare prefix", () => {
    expect(
      errorText('Step "Sort rows" has a lane reference to "Limit", which is a descendant', step),
    ).toBe(
      'Couldn\'t save: Step "Sort rows" has a lane reference to "Limit", which is a descendant. Your draft is still here.',
    );
  });

  it("keeps a subject-not-first message whole (full DraftDiff text, ends in a parenthesis)", () => {
    expect(
      errorText(
        'outputs[0]: nodeStepId "Sort rows" is not a step of the draft (a new step is named by nodeStepClientId)',
        step,
      ),
    ).toBe(
      'Couldn\'t save: outputs[0]: nodeStepId "Sort rows" is not a step of the draft (a new step is named by nodeStepClientId). Your draft is still here.',
    );
  });

  it("uses the bare prefix with no subject", () => {
    expect(errorText("bad", null)).toBe("Couldn't save: bad. Your draft is still here.");
  });
});
