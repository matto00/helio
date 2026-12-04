// PipelineSpine.test.tsx -- HEL-1582: the spine rendered directly (desktop and phone variants share it). Ported from
// the retired river view's tests: the per-step node path in each row's title (HEL-985), analyze warnings reaching
// every lane and root (HEL-1414), and reorder in every root's trunk lane (HEL-1007). Fixtures carry explicit
// `rootId` / `parentStepId` and `position` at every branch point (`buildLaneGraph` mis-shapes the tree on an implicit
// one).

import { useCallback, useMemo, useState } from "react";
import { screen } from "@testing-library/react";
import { renderWithStore } from "../../../../test/renderWithStore";
import { buildLaneGraph } from "../../state/stepTree";
import type { AnalyzeWarning, PipelineRoot } from "../../types/pipelineStep";
import type { Step } from "../../types/step";
import { PipelineSpine } from "./PipelineSpine";
import { useSpineStepActions } from "./useSpineStepActions";
import { step, ROOTS, rowOf } from "../../test/PipelineSpineFixtures";

// `StepPalette` (mounted closed by the step actions) renders on the shared Modal, whose dialog methods jsdom lacks;
// its catalog fetch is mocked so mounting never reaches the real httpClient.
beforeEach(() => {
  HTMLDialogElement.prototype.showModal = jest.fn(function (this: HTMLDialogElement) {
    this.setAttribute("open", "");
  });
  HTMLDialogElement.prototype.close = jest.fn(function (this: HTMLDialogElement) {
    this.removeAttribute("open");
  });
});
jest.mock("../../services/pipelineService", () =>
  require("../../test/PipelineSpineMockFactories").pipelineServiceMock(),
);

interface HarnessProps {
  initialSteps: Step[];
  roots?: PipelineRoot[];
  variant?: "desktop" | "phone";
  getAnalyzeWarnings?: (stepId: string) => AnalyzeWarning[];
  /** Models the CR2 guard / a failed PUT: the reorder resolves without changing the steps. */
  refuse?: boolean;
  onReorderSteps?: (order: Step[]) => void;
  canEdit?: boolean;
}

/** Mirrors the page: applies a reorder optimistically, like `handleReorderSteps`. */
function Harness({
  initialSteps,
  roots = ROOTS,
  variant = "desktop",
  getAnalyzeWarnings = () => [],
  refuse = false,
  onReorderSteps,
  canEdit = true,
}: HarnessProps) {
  const [steps, setSteps] = useState<Step[]>(initialSteps);
  const laneGraph = useMemo(() => buildLaneGraph(steps, roots), [steps, roots]);
  const reorder = useCallback(
    async (next: Step[]) => {
      onReorderSteps?.(next);
      if (!refuse) setSteps(next);
    },
    [refuse, onReorderSteps],
  );
  const actions = useSpineStepActions({
    laneGraph,
    roots,
    onAddStep: jest.fn(),
    onInsertStep: jest.fn(),
    onAddLaneStep: jest.fn(),
    onAddOutput: jest.fn(),
    onAddRoot: jest.fn(),
    onInstantiateShape: jest.fn(async () => {}),
    onReorderSteps: reorder,
    canEdit,
  });
  return (
    <>
      <PipelineSpine
        variant={variant}
        pipelineId="pipe-1"
        actions={actions}
        steps={steps}
        laneGraph={laneGraph}
        roots={roots}
        sourceByRootId={{}}
        outputs={[]}
        selectedStepId={null}
        stepCount={steps.length}
        rowCountFor={() => null}
        countsPartial={false}
        getAnalyzeValidationError={() => undefined}
        getAnalyzeWarnings={getAnalyzeWarnings}
        stepSaveErrors={{}}
        creatingStepIds={new Set<string>()}
        onSelectStep={jest.fn()}
        onEditSource={jest.fn()}
        onRemoveRoot={jest.fn()}
        onAddOutput={jest.fn()}
        onOpenOutput={jest.fn()}
        onOpenOutputHistory={jest.fn()}
        canEdit={canEdit}
      />
      {actions.dialogs}
      <button type="button" onClick={() => setSteps((prev) => prev.map((s) => ({ ...s })))}>
        unrelated edit
      </button>
    </>
  );
}

// ---- HEL-985: nodePath wiring ---------------------------------------------------------------------------------

describe("PipelineSpine -- the node path is each row's title (HEL-985)", () => {
  const f = (
    id: string,
    label: string,
    parentStepId: string | undefined,
    extra: Partial<Step> = {},
  ) => step(id, "filter", label, { parentStepId, ...extra });
  // Root 1's trunk r1a -> r1b -> r1c; a one-step lane off r1b; a two-step lane off r1c with a lane nested under it;
  // root 2's own head.
  const r1a = f("r1a", "Trunk one", undefined, { rootId: "root-1" });
  const r1b = f("r1b", "Trunk two", "r1a", { position: 0 });
  const r1c = f("r1c", "Trunk three", "r1b", { position: 0 });
  const lane1a = f("lane1a", "Solo lane step", "r1b", { position: 1 });
  const laneA = f("laneA", "Two lane first", "r1c", { position: 1 });
  const laneB = f("laneB", "Two lane second", "laneA", { position: 0 });
  const laneC = f("laneC", "Nested lane step", "laneB", { position: 1 });
  const r2a = f("r2a", "Root two step", undefined, { rootId: "root-2" });
  const STEPS = [r1a, r1b, r1c, lane1a, laneA, laneB, laneC, r2a];

  /** The title of the row's own wrapper (never a bare ancestor `[title]` walk, which a titled lane or column
   *  would hijack); throws distinctly for a missing wrapper and a missing title. */
  function titleFor(label: string): string {
    const wrapper = rowOf(label);
    if (!wrapper.hasAttribute("title")) throw new Error(`Row "${label}" has no title attribute`);
    return wrapper.getAttribute("title") ?? "";
  }

  it.each([
    ["Trunk one", "root:root-1 > r1a"],
    ["Trunk three", "root:root-1 > r1a > r1b > r1c"],
    ["Solo lane step", "root:root-1 > r1a > r1b > lane1a"],
    ["Two lane first", "root:root-1 > r1a > r1b > r1c > laneA"],
    ["Nested lane step", "root:root-1 > r1a > r1b > r1c > laneA > laneB > laneC"],
    ["Root two step", "root:root-2 > r2a"],
  ])("%s carries %s (desktop and phone variants alike)", (label, expected) => {
    for (const variant of ["desktop", "phone"] as const) {
      const { unmount } = renderWithStore(<Harness initialSteps={STEPS} variant={variant} />);
      expect(titleFor(label)).toBe(expected);
      unmount();
    }
  });

  it("renders the expected shape: both roots, three branch lanes, no accidental collapse to one root", () => {
    renderWithStore(<Harness initialSteps={STEPS} />);
    expect(screen.getByText("From Shipments")).toBeInTheDocument();
    expect(screen.getAllByRole("group", { name: "Lane" })).toHaveLength(3);
  });

  it("a titled ancestor of the row does not hijack the resolved title, and a row without one is reported", () => {
    renderWithStore(<Harness initialSteps={STEPS} />);
    const wrapper = rowOf("Trunk one");
    const ancestor = wrapper.parentElement!;
    ancestor.setAttribute("title", "ancestor title");
    expect(titleFor("Trunk one")).toBe("root:root-1 > r1a");
    wrapper.removeAttribute("title");
    expect(() => titleFor("Trunk one")).toThrow(/no title attribute/);
  });
});

// ---- HEL-1414: warnings reach branch lanes and extra roots ---------------------------------------------------

describe("PipelineSpine -- analyze warnings reach every lane and root (HEL-1414)", () => {
  const warn = (stepId: string): AnalyzeWarning[] => [
    { stepId, code: "join-column-renamed", message: `warning for ${stepId}` },
  ];
  const only = (id: string) => (stepId: string) => (stepId === id ? warn(id) : []);
  const warned = () =>
    screen
      .getAllByRole("button", { name: /^Step \d+:/ })
      .filter((b) => /schema warning/.test(b.getAttribute("aria-label") ?? ""));

  it("a one-step branch lane's row carries its step's warning", () => {
    const trunk = step("a", "filter", "Filter rows", { rootId: "root-1" });
    const cont = step("c", "sort", "Sort rows", { parentStepId: "a", position: 0 });
    const lane = step("b", "limit", "Limit rows", { parentStepId: "a", position: 1 });
    renderWithStore(<Harness initialSteps={[trunk, cont, lane]} getAnalyzeWarnings={only("b")} />);
    expect(warned()).toHaveLength(1);
    expect(warned()[0]).toHaveAccessibleName(/^Step 1: Limit rows.*1 schema warning$/);
    expect(rowOf("Limit rows").closest(".spine-lane--sub")).not.toBeNull();
  });

  it("a multi-step branch lane's second row carries its step's warning", () => {
    const trunk = step("a", "filter", "Filter rows", { rootId: "root-1" });
    const cont = step("c", "sort", "Sort rows", { parentStepId: "a", position: 0 });
    const head = step("b", "limit", "Limit rows", { parentStepId: "a", position: 1 });
    const second = step("d", "cast", "Cast type", { parentStepId: "b", position: 2 });
    renderWithStore(
      <Harness initialSteps={[trunk, cont, head, second]} getAnalyzeWarnings={only("d")} />,
    );
    expect(warned()).toHaveLength(1);
    expect(warned()[0]).toHaveAccessibleName(/^Step \d+: Cast type.*1 schema warning$/);
  });

  it("a non-first root's row carries its step's warning", () => {
    const trunk = step("a", "filter", "Filter rows", { rootId: "root-1" });
    const second = step("r2", "sort", "Sort rows", { rootId: "root-2" });
    renderWithStore(<Harness initialSteps={[trunk, second]} getAnalyzeWarnings={only("r2")} />);
    expect(warned()).toHaveLength(1);
    expect(warned()[0]).toHaveAccessibleName(/^Step 1: Sort rows/);
  });

  it("GUARD: with no warnings supplied no row carries one", () => {
    const trunk = step("a", "filter", "Filter rows", { rootId: "root-1" });
    renderWithStore(<Harness initialSteps={[trunk]} />);
    expect(warned()).toHaveLength(0);
  });
});

// ---- HEL-1648: pipeline-scoped sample labels on the phone variant -----------------------------------------------

afterEach(() => jest.restoreAllMocks());
