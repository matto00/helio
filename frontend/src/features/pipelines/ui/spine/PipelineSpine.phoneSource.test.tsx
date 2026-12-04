// PipelineSpine.test.tsx -- HEL-1582: the spine rendered directly (desktop and phone variants share it). Ported from
// the retired river view's tests: the per-step node path in each row's title (HEL-985), analyze warnings reaching
// every lane and root (HEL-1414), and reorder in every root's trunk lane (HEL-1007). Fixtures carry explicit
// `rootId` / `parentStepId` and `position` at every branch point (`buildLaneGraph` mis-shapes the tree on an implicit
// one).

import { useCallback, useMemo, useState } from "react";
import { act, fireEvent, screen, within } from "@testing-library/react";
import { renderWithStore } from "../../../../test/renderWithStore";
import { ownedSource } from "../../../sources/test/sampleFixtures";
import * as sampleAccess from "../../../sources/hooks/useSourceSampleAccess";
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
const ids = (order: Step[]) => order.map((s) => s.id);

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

// ---- HEL-1007: reorder in every root's trunk lane ------------------------------------------------------------

describe("PipelineSpine -- reorder in every root's trunk lane (HEL-1007)", () => {
  // Root 1 (Orders): Filter -> Limit.   Root 2 (Shipments): Sort -> Cast -> Select.
  const a = step("a", "filter", "Filter rows", { rootId: "root-1" });
  const b = step("b", "limit", "Limit rows", { parentStepId: "a", position: 0 });
  const x = step("x", "sort", "Sort rows", { rootId: "root-2" });
  const y = step("y", "cast", "Cast type", { parentStepId: "x" });
  const z = step("z", "select", "Select fields", { parentStepId: "y" });
  const TWO_LANES = [a, b, x, y, z];

  function openMenu(label: string) {
    fireEvent.click(
      within(rowOf(label)).getByRole("button", { name: new RegExp(`^Step actions for ${label}`) }),
    );
  }
  const item = (name: string | RegExp) => screen.getByRole("menuitem", { name });
  const trunkOf = (order: Step[], rootId: string) =>
    buildLaneGraph(order, ROOTS).lanes.find(
      (l) => l.parentStepId === undefined && l.rootId === rootId,
    )!;

  it("Move up in root 2's lane reorders only root 2's trunk, passing the whole pipeline", () => {
    const onReorderSteps = jest.fn();
    renderWithStore(<Harness initialSteps={TWO_LANES} onReorderSteps={onReorderSteps} />);
    openMenu("Select fields");
    fireEvent.click(item("Move step up in Shipments"));

    expect(onReorderSteps).toHaveBeenCalledTimes(1);
    const order = onReorderSteps.mock.calls[0][0] as Step[];
    expect(ids(trunkOf(order, "root-1").steps)).toEqual(["a", "b"]);
    expect(ids(trunkOf(order, "root-2").steps)).toEqual(["x", "z", "y"]);
    // Every step keeps its owning root: only the head carries `rootId`.
    expect(order.find((s) => s.id === "x")?.rootId).toBe("root-2");
    expect(order.find((s) => s.id === "a")?.rootId).toBe("root-1");
  });

  it("moving a non-first root's second step into head position carries rootId with it (no orphaned root)", () => {
    const onReorderSteps = jest.fn();
    renderWithStore(<Harness initialSteps={TWO_LANES} onReorderSteps={onReorderSteps} />);
    openMenu("Cast type");
    fireEvent.click(item("Move step up in Shipments"));

    const order = onReorderSteps.mock.calls[0][0] as Step[];
    expect(ids(trunkOf(order, "root-2").steps)).toEqual(["y", "x", "z"]);
    expect(order.find((s) => s.id === "y")?.rootId).toBe("root-2");
    expect(order.find((s) => s.id === "x")?.rootId).toBeUndefined();
  });

  it("Move down works in root 2's lane and is disabled by position at the lane's ends", () => {
    const onReorderSteps = jest.fn();
    renderWithStore(<Harness initialSteps={TWO_LANES} onReorderSteps={onReorderSteps} />);

    openMenu("Sort rows");
    expect(item("Move step up in Shipments")).toBeDisabled();
    expect(item("Move step down in Shipments")).toBeEnabled();
    fireEvent.click(item("Move step down in Shipments"));
    expect(ids(trunkOf(onReorderSteps.mock.calls[0][0] as Step[], "root-2").steps)).toEqual([
      "y",
      "x",
      "z",
    ]);

    openMenu("Select fields");
    expect(item("Move step down in Shipments")).toBeDisabled();
    expect(item("Move step up in Shipments")).toBeEnabled();
  });

  it("the Move items name their lane by the root's source name, for root 0 and root 2 alike", () => {
    renderWithStore(<Harness initialSteps={TWO_LANES} />);
    openMenu("Filter rows");
    expect(item("Move step up in Orders")).toBeInTheDocument();
    expect(item("Move step down in Orders")).toBeInTheDocument();
    fireEvent.keyDown(item("Move step up in Orders"), { key: "Escape" });
    openMenu("Cast type");
    expect(item("Move step up in Shipments")).toBeInTheDocument();
  });

  it("drag-reorder works inside root 2's lane (drag the last step above the first)", () => {
    const onReorderSteps = jest.fn();
    renderWithStore(<Harness initialSteps={TWO_LANES} onReorderSteps={onReorderSteps} />);

    fireEvent.dragStart(rowOf("Select fields").querySelector(".spine-row__grip")!);
    fireEvent.dragOver(rowOf("Sort rows"));
    fireEvent.drop(rowOf("Sort rows"));

    expect(onReorderSteps).toHaveBeenCalledTimes(1);
    expect(ids(trunkOf(onReorderSteps.mock.calls[0][0] as Step[], "root-2").steps)).toEqual([
      "z",
      "x",
      "y",
    ]);
  });

  it("a drop onto a DIFFERENT root's lane is ignored (no cross-lane / cross-root move)", () => {
    const onReorderSteps = jest.fn();
    const { container } = renderWithStore(
      <Harness initialSteps={TWO_LANES} onReorderSteps={onReorderSteps} />,
    );

    fireEvent.dragStart(rowOf("Select fields").querySelector(".spine-row__grip")!); // root 2
    const over = fireEvent.dragOver(rowOf("Filter rows")); // root 1's row
    fireEvent.drop(rowOf("Filter rows"));

    // `dragOver` was NOT `preventDefault`ed there (the browser shows a no-drop cursor) and no drop indicator
    // was drawn in the other lane.
    expect(over).toBe(true);
    expect(container.querySelector(".spine-lane__drop-indicator")).toBeNull();
    expect(onReorderSteps).not.toHaveBeenCalled();
  });

  it("a one-step root lane's row has both Move items disabled by position", () => {
    renderWithStore(<Harness initialSteps={[a, b, x]} />);
    openMenu("Sort rows");
    expect(item("Move step up in Shipments")).toBeDisabled();
    expect(item("Move step down in Shipments")).toBeDisabled();
  });

  it("a branch lane's rows have no Move items and no drag grip", () => {
    // Orders: a -> b (trunk), plus a branch lane off `a`: t1 -> t2.
    const t1 = step("t1", "rename", "Rename column", { parentStepId: "a", position: 1 });
    const t2 = step("t2", "dedupe", "Dedupe rows", { parentStepId: "t1" });
    renderWithStore(<Harness initialSteps={[a, b, t1, t2, x]} />);
    for (const label of ["Rename column", "Dedupe rows"]) {
      expect(rowOf(label).querySelector(".spine-row__grip")).toBeNull();
      openMenu(label);
      expect(screen.queryByRole("menuitem", { name: /^Move step/ })).toBeNull();
      fireEvent.keyDown(screen.getByRole("menuitem", { name: "Branch from here" }), {
        key: "Escape",
      });
    }
    openMenu("Filter rows");
    expect(item("Move step down in Orders")).toBeEnabled();
  });

  it("the phone variant has no drag grip and no per-row menu at all (Move lives in the step sheet)", () => {
    renderWithStore(<Harness initialSteps={TWO_LANES} variant="phone" />);
    expect(document.querySelector(".spine-row__grip")).toBeNull();
    expect(screen.queryByRole("button", { name: /^Step actions for/ })).toBeNull();
  });

  describe("focus follows the moved step", () => {
    it("after Move up, focus is on the moved step's own row, in the lane it moved in", async () => {
      renderWithStore(<Harness initialSteps={TWO_LANES} />);
      openMenu("Select fields");
      await act(async () => {
        fireEvent.click(item("Move step up in Shipments"));
      });
      expect(document.activeElement).toBe(
        within(rowOf("Select fields")).getByRole("button", { name: /^Step 2: Select fields/ }),
      );
    });

    it("a refused reorder leaves no stale pending focus: a later unrelated change never steals focus", async () => {
      renderWithStore(<Harness initialSteps={TWO_LANES} refuse />);
      openMenu("Select fields");
      await act(async () => {
        fireEvent.click(item("Move step up in Shipments")); // refused: no commit consumes the pending focus
      });

      const elsewhere = screen.getByRole("button", { name: "unrelated edit" });
      elsewhere.focus();
      await act(async () => {
        fireEvent.click(elsewhere); // a new `laneGraph` for the focus effect
      });
      expect(document.activeElement).toBe(elsewhere);
    });
  });
});

// ---- HEL-1648: pipeline-scoped sample labels on the phone variant -----------------------------------------------

afterEach(() => jest.restoreAllMocks());

describe("PipelineSpine (phone) -- source sample labels are scoped to the pipeline (HEL-1648)", () => {
  const sources = {
    items: [ownedSource("src-1")],
    status: "succeeded" as const,
    error: null,
    errorKind: null,
    selectedSourceId: null,
    addModalOpen: false,
    references: {},
    referencesStatus: "idle" as const,
  };

  it("an owned source can be refreshed; a shared one waits for analyze's role, with no refresh control", () => {
    renderWithStore(<Harness initialSteps={[]} variant="phone" />, { sources } as never);
    expect(screen.getByRole("button", { name: "Refresh sample of Orders" })).toBeInTheDocument();
    expect(screen.getByText("Loading sample…")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Refresh sample of Shipments" })).toBeNull();
  });

  it("an editor on the pipeline may refresh a source they do not own", () => {
    // The role comes from analyze (not modelled by the test store): an editor's access is "yes" for any source.
    jest.spyOn(sampleAccess, "useSourceSampleAccess").mockReturnValue("yes");
    renderWithStore(<Harness initialSteps={[]} variant="phone" />, { sources } as never);
    expect(screen.getByRole("button", { name: "Refresh sample of Shipments" })).toBeInTheDocument();
  });
});

// ---- HEL-1794: the viewer's per-root empty line --------------------------------------------------------------

describe("PipelineSpine -- a source with no steps (HEL-1794)", () => {
  const onlyFirstRoot = [step("a1", "filter", "Only step", { rootId: "root-1", position: 0 })];

  it("tells an editor to join the source, and a viewer only that no step uses it", () => {
    const { unmount } = renderWithStore(<Harness initialSteps={onlyFirstRoot} canEdit />);
    expect(
      screen.getByText("No steps yet — join this source into another lane's step to use it."),
    ).toBeVisible();
    unmount();
    renderWithStore(<Harness initialSteps={onlyFirstRoot} canEdit={false} />);
    expect(screen.getByText("No steps use this source yet.")).toBeVisible();
    expect(screen.queryByText(/join this source/)).toBeNull();
  });
});
