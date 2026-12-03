// HEL-1483 -- an in-app switch between pipelines (`/pipelines/A` -> `/pipelines/B`, no reload) must
// leave the editor showing exactly B's persisted steps. The router reuses the same component
// instance for a `:id` change, so every per-pipeline piece of page state has to be reset by the
// exported `PipelineDetailPage` itself (it renders exactly what AppRoutes renders for the route).
import { useEffect } from "react";
import { act, fireEvent, render, screen, waitFor } from "@testing-library/react";
import { MemoryRouter, Route, Routes, useNavigate } from "react-router-dom";
import { Provider } from "react-redux";
import { ThemeProvider } from "../../../theme/ThemeProvider";
import { submitPipelineRun } from "../state/pipelinesSlice";
import { OverlayProvider } from "../../../shared/chrome/OverlayProvider";
import { PipelineDetailPage } from "./PipelineDetailPage";
import {
  analyzePipeline,
  fetchRunHistory,
  getPipelineById,
  getPipelineSchedule,
  getPipelineStepCatalog,
  getPipelineSteps,
  addPipelineRoot,
  removePipelineRoot,
  runPipeline,
  updatePipelineStep,
} from "../services/pipelineService";
import { httpClient } from "../../../services/httpClient";
import type { PipelineStep, PipelineSummary } from "../types/pipelineStep";
import { installPhoneShell } from "./pipelineDetailPageTestUtils";
import { stubDialogMethods } from "./pipelineMobileTestKit";
import { makeStore, stepButtons } from "../test/PipelineDetailPageSwitchHelpers";

jest.mock("../../../services/httpClient", () => ({
  httpClient: { get: jest.fn(), post: jest.fn(), patch: jest.fn(), delete: jest.fn() },
}));
jest.mock("../services/pipelineService", () => ({
  fetchPipelines: jest.fn(),
  fetchRunHistory: jest.fn(),
  getPipelineById: jest.fn(),
  getPipelineSteps: jest.fn(),
  analyzePipeline: jest.fn(),
  getPipelineSchedule: jest.fn(),
  getPipelineStepCatalog: jest.fn(),
  getPipelineShapeCatalog: jest.fn(),
  listPipelinePermissions: jest.fn(),
  runPipeline: jest.fn(),
  addPipelineRoot: jest.fn(),
  removePipelineRoot: jest.fn(),
  updatePipelineStep: jest.fn(),
  updatePipelineStepEnabled: jest.fn(),
  reorderPipelineSteps: jest.fn(),
  createPipelineStep: jest.fn(),
  duplicatePipelineStep: jest.fn(),
  deletePipelineStep: jest.fn(),
}));
jest.mock("../services/outputService", () => ({
  ...jest.requireActual("../services/outputService"),
  listOutputs: jest.fn().mockResolvedValue([]),
}));

// Capture the page's real handleAddRoot / handleRemoveRoot (handed to the step actions and the spine by the phone
// layout, as by the desktop one) while still rendering the real thing, so a test can start a root add/remove on A and
// let it outlive A's page.
const mockHeader: {
  props: { onAddRoot: (sourceId: string) => void; onRemoveRoot: (rootId: string) => void } | null;
} = { props: null };
jest.mock("./spine/useSpineStepActions", () => {
  const actual = jest.requireActual("./spine/useSpineStepActions");
  return {
    useSpineStepActions: (args: { onAddRoot: (sourceId: string) => void }) => {
      mockHeader.props = {
        onRemoveRoot: () => {},
        ...mockHeader.props,
        onAddRoot: args.onAddRoot,
      };
      return actual.useSpineStepActions(args);
    },
  };
});
jest.mock("./spine/PipelineSpine", () => {
  const actual = jest.requireActual("./spine/PipelineSpine");
  return {
    PipelineSpine: (props: { onRemoveRoot: (rootId: string) => void }) => {
      mockHeader.props = {
        onAddRoot: () => {},
        ...mockHeader.props,
        onRemoveRoot: props.onRemoveRoot,
      };
      return actual.PipelineSpine(props);
    },
  };
});

function pipelineOf(id: string): PipelineSummary {
  return {
    id,
    name: `Pipeline ${id}`,
    roots: [{ id: `root-${id}`, dataSourceId: "src-1", dataSourceName: "Test Source" }],
    lastRunStatus: null,
    lastRunAt: null,
    lastRunRowCount: null,
  };
}

function limitStep(pid: string, stepId: string, count: number, parent?: string): PipelineStep {
  return {
    id: stepId,
    pipelineId: pid,
    position: 0,
    type: "limit",
    config: { count },
    createdAt: "",
    updatedAt: "",
    ...(parent ? { parentStepId: parent } : { rootId: `root-${pid}` }),
  } as PipelineStep;
}

// A: three steps. B: one step.
const A_STEPS = [
  limitStep("A", "a1", 11),
  limitStep("A", "a2", 12, "a1"),
  limitStep("A", "a3", 13, "a2"),
];
const B_STEPS = [limitStep("B", "b1", 21)];

function analyzeOf(id: string, steps: PipelineStep[]) {
  return {
    id,
    name: `Pipeline ${id}`,
    sourceSchemas: [{ rootId: `root-${id}`, sourceSchema: [] }],
    steps: steps.map((s) => ({ stepId: s.id, inputSchema: [], outputSchema: [] })),
    costVerdict: { autoRunnable: true, stepCount: steps.length, reasons: [], canRun: true },
    callerRole: "owner",
    warnings: [],
  };
}

let navigateTo: (path: string) => void = () => {};
function Nav() {
  const navigate = useNavigate();
  useEffect(() => {
    navigateTo = (path) => navigate(path);
  }, [navigate]);
  return null;
}

function renderAt(path: string) {
  const store = makeStore();
  render(
    <MemoryRouter initialEntries={[path]}>
      <ThemeProvider>
        <Provider store={store}>
          <OverlayProvider>
            <Nav />
            <Routes>
              <Route path="/pipelines/:id" element={<PipelineDetailPage />} />
              <Route path="/other" element={<div>Elsewhere</div>} />
            </Routes>
          </OverlayProvider>
        </Provider>
      </ThemeProvider>
    </MemoryRouter>,
  );
  return store;
}

/** Ids `getPipelineById` was called with after the first `since` calls (A's own mount call is
 *  legitimately before the switch, so the no-refetch assertions scope to calls after it). */
const getPipelineByIdIdsSince = (since: number) =>
  jest
    .mocked(getPipelineById)
    .mock.calls.slice(since)
    .map((c) => c[0]);

let aSteps: PipelineStep[];
beforeEach(() => {
  aSteps = A_STEPS;
  stubDialogMethods();
  jest.mocked(fetchRunHistory).mockResolvedValue([]);
  jest.mocked(getPipelineById).mockImplementation((id: string) => Promise.resolve(pipelineOf(id)));
  jest
    .mocked(getPipelineSteps)
    .mockImplementation((id: string) => Promise.resolve(id === "A" ? aSteps : B_STEPS));
  jest
    .mocked(analyzePipeline)
    .mockImplementation((id: string) =>
      Promise.resolve(analyzeOf(id, id === "A" ? aSteps : B_STEPS) as never),
    );
  jest.mocked(getPipelineSchedule).mockRejectedValue({
    isAxiosError: true,
    response: { status: 404, data: undefined },
  });
  jest.mocked(getPipelineStepCatalog).mockResolvedValue({ groups: [], steps: [] });
  jest.mocked(updatePipelineStep).mockResolvedValue(undefined as never);
  jest.mocked(httpClient.get).mockResolvedValue({ data: { rows: [], rowCount: 0 } });
});
afterEach(() => {
  jest.clearAllMocks();
});

// The page logic under test is layout-independent; this file runs it through the phone layout (HEL-1582). jsdom has
// no `matchMedia`, so stub the phone shell.
let restorePhoneShell: () => void = () => {};
beforeEach(() => {
  restorePhoneShell = installPhoneShell();
});
afterEach(() => {
  restorePhoneShell();
});

describe("PipelineDetailPage -- in-app pipeline switch (HEL-1483)", () => {
  it("does not show A's name while B's pipeline is still loading (D5c)", async () => {
    jest
      .mocked(getPipelineById)
      .mockImplementation((id: string) =>
        id === "B" ? new Promise<PipelineSummary>(() => {}) : Promise.resolve(pipelineOf(id)),
      );
    renderAt("/pipelines/A");
    await waitFor(() => expect(stepButtons()).toHaveLength(3));
    act(() => navigateTo("/pipelines/B"));
    expect(screen.queryByText("Pipeline A")).toBeNull();
    expect(stepButtons()).toHaveLength(0);
    // Let B's mount fetches (steps, analyze, ...) land inside act, not after the test returns.
    await act(async () => {});
    expect(screen.queryByText("Pipeline A")).toBeNull();
  });

  it("A's late run result does not land on B (D5b)", async () => {
    let resolveRun: (v: unknown) => void = () => {};
    jest.mocked(runPipeline).mockImplementation(
      () =>
        new Promise((r) => {
          resolveRun = r;
        }) as never,
    );
    const store = renderAt("/pipelines/A");
    await waitFor(() => expect(stepButtons()).toHaveLength(3));
    let pending: Promise<unknown> = Promise.resolve();
    act(() => {
      pending = store.dispatch(submitPipelineRun({ pipelineId: "A" }) as never) as never;
    });
    act(() => navigateTo("/pipelines/B"));
    await waitFor(() => expect(screen.getByText("Pipeline B")).toBeInTheDocument());
    await act(async () => {
      resolveRun({ rowCount: 1, rows: [{ x: 1 }], stepRowCounts: { a1: 1 }, sourceRowCount: 1 });
      await pending;
    });
    const s = store.getState().pipelines;
    expect(s.runStatus).toBeNull();
    expect(s.runResult).toBeNull();
    expect(s.runStepRowCounts).toEqual({});
  });

  // Skeptic final-gate CR1: A's root add/remove continuation resolves AFTER the switch. Its page is
  // unmounted, so it must issue no refetch of A (`mountedRef` gate in
  // `usePipelineRootAndToggleActions`); B's page converges to B's own data.
  it("B converges to its own pipeline and steps when A's add-root continuation resolves after the switch, with no refetch of A", async () => {
    let resolveAdd: (v: unknown) => void = () => {};
    jest.mocked(addPipelineRoot).mockImplementation(
      () =>
        new Promise((r) => {
          resolveAdd = r;
        }) as never,
    );
    renderAt("/pipelines/A");
    await waitFor(() => expect(stepButtons()).toHaveLength(3));
    const addRootOnA = mockHeader.props!.onAddRoot;
    act(() => addRootOnA("src-1"));
    const callsAtSwitch = jest.mocked(getPipelineById).mock.calls.length;
    // Hold B's own pipeline response so A's late refetch lands while B's is outstanding.
    let resolveB: (p: PipelineSummary) => void = () => {};
    jest.mocked(getPipelineById).mockImplementation((id: string) =>
      id === "B"
        ? new Promise<PipelineSummary>((r) => {
            resolveB = r;
          })
        : Promise.resolve(pipelineOf(id)),
    );
    act(() => navigateTo("/pipelines/B"));
    await act(async () => {
      resolveAdd({});
    });
    await act(async () => {
      resolveB(pipelineOf("B"));
    });
    await waitFor(() => expect(screen.getByText("Pipeline B")).toBeInTheDocument());
    await waitFor(() => expect(stepButtons()).toHaveLength(1));
    expect(screen.queryByLabelText("Loading pipeline")).toBeNull();
    expect(getPipelineByIdIdsSince(callsAtSwitch)).not.toContain("A");
  });

  it("B converges when A's remove-root continuation resolves after the switch, with no refetch of A", async () => {
    let resolveRemove: (v: unknown) => void = () => {};
    jest.mocked(removePipelineRoot).mockImplementation(
      () =>
        new Promise((r) => {
          resolveRemove = r;
        }) as never,
    );
    renderAt("/pipelines/A");
    await waitFor(() => expect(stepButtons()).toHaveLength(3));
    const removeRootOnA = mockHeader.props!.onRemoveRoot;
    act(() => removeRootOnA("root-A"));
    const callsAtSwitch = jest.mocked(getPipelineById).mock.calls.length;
    let resolveB: (p: PipelineSummary) => void = () => {};
    jest.mocked(getPipelineById).mockImplementation((id: string) =>
      id === "B"
        ? new Promise<PipelineSummary>((r) => {
            resolveB = r;
          })
        : Promise.resolve(pipelineOf(id)),
    );
    act(() => navigateTo("/pipelines/B"));
    await act(async () => {
      resolveRemove({ removedStepCount: 0, removedOutputCount: 0 });
    });
    await act(async () => {
      resolveB(pipelineOf("B"));
    });
    await waitFor(() => expect(screen.getByText("Pipeline B")).toBeInTheDocument());
    await waitFor(() => expect(stepButtons()).toHaveLength(1));
    expect(screen.queryByLabelText("Loading pipeline")).toBeNull();
    expect(getPipelineByIdIdsSince(callsAtSwitch)).not.toContain("A");
  });

  // Evaluator cycle 3 CR1: B fully loaded, then A's root continuation resolves after the switch. A's
  // page is unmounted, so it issues no refetch of A (which would supersede the singleton); B's
  // editor must stay mounted (no page skeleton), so B's unsaved edit survives in its draft.
  it.each(["add-root", "remove-root"])(
    "keeps B's editor (and its pending edit) when A's %s continuation resolves after the switch, with no refetch of A",
    async (name) => {
      let resolveRoot: (v: unknown) => void = () => {};
      const held = new Promise((r) => {
        resolveRoot = r;
      });
      jest.mocked(addPipelineRoot).mockImplementation(() => held as never);
      jest.mocked(removePipelineRoot).mockImplementation(() => held as never);
      renderAt("/pipelines/A");
      await waitFor(() => expect(stepButtons()).toHaveLength(3));
      const start =
        name === "add-root"
          ? mockHeader.props!.onAddRoot.bind(null, "src-1")
          : mockHeader.props!.onRemoveRoot.bind(null, "root-A");
      act(() => start());
      const callsAtSwitch = jest.mocked(getPipelineById).mock.calls.length;
      act(() => navigateTo("/pipelines/B"));
      await waitFor(() => expect(stepButtons()).toHaveLength(1));
      fireEvent.click(stepButtons()[0]);
      fireEvent.change(await screen.findByRole("spinbutton", { name: /row limit/i }), {
        target: { value: "55" },
      });
      // With B's draft open: A's continuation resolves (and, unmounted, refetches nothing).
      await act(async () => {
        resolveRoot({ removedStepCount: 0, removedOutputCount: 0 });
      });
      expect(getPipelineByIdIdsSince(callsAtSwitch)).not.toContain("A");
      expect(screen.queryByLabelText("Loading pipeline")).toBeNull();
      expect(screen.getByRole("spinbutton", { name: /row limit/i })).toHaveValue(55);
      expect(screen.getByText("Draft · unsaved changes")).toBeInTheDocument();
      expect(updatePipelineStep).not.toHaveBeenCalled();
    },
  );
});
